package knowitall.odds;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Exact odds from drop-list trees (MODEL.md §1, "Odds"; INTERACTIONS-AND-DROPS.md). Per item it works out
 * the chance of none, the mean count and the range for one roll, then for one gathering event. It follows the
 * reference tool (`reference\hytale\tools\gen-drops.py`, class {@code Odds}) step for step, so its 718 lists are
 * the conformance cases.
 */
public final class DropOdds {
    private final Map<String, DropNode> lists;
    private final TreeSet<String> notes = new TreeSet<>();

    /** {@code lists}: every drop list by id (the catalogue's). */
    public DropOdds(Map<String, DropNode> lists) {
        this.lists = lists;
    }

    /** Problems met so far: {@code missing:<id>} (a list nobody defines), {@code cycle:<id>}. In name order. */
    public List<String> notes() {
        return new ArrayList<>(notes);
    }

    /** Per item: q (chance of none), mean, lo, hi, for one roll. */
    private static final class S {
        final double q;
        final double mean;
        final int lo;
        final int hi;

        S(double q, double mean, int lo, int hi) {
            this.q = q;
            this.mean = mean;
            this.lo = lo;
            this.hi = hi;
        }
    }

    private static final S NONE = new S(1.0, 0.0, 0, 0);

    /** The odds of one gathering event: {@code list} rolled {@code quantity} times, plus {@code item} × quantity. */
    public List<ItemOdds> event(String listId, int quantity, String item) {
        DropNode top = listId == null ? null : lists.get(listId);
        if (listId != null && top == null) notes.add("missing:" + listId);
        return event(top, quantity, item);
    }

    /** As {@link #event(String, int, String)}, for an inline tree (a block's own drop container). */
    public List<ItemOdds> event(DropNode top, int quantity, String item) {
        Map<String, ItemOdds> out = new TreeMap<>();
        if (top != null) {
            for (Map.Entry<String, S> e : roll(top, new ArrayList<>()).entrySet()) {
                S s = e.getValue();
                out.put(e.getKey(), new ItemOdds(e.getKey(), 1 - Math.pow(s.q, quantity), s.mean * quantity, s.lo * quantity, s.hi * quantity));
            }
        }
        if (item != null) {
            ItemOdds s = out.get(item);
            double mean = s == null ? 0 : s.mean;
            int lo = s == null ? 0 : s.min;
            int hi = s == null ? 0 : s.max;
            out.put(item, new ItemOdds(item, 1.0, mean + quantity, lo + quantity, hi + quantity));
        }
        return new ArrayList<>(out.values());
    }

    private Map<String, S> roll(DropNode c, List<String> seen) {
        switch (c.type) {
            case SINGLE: {
                Map<String, S> m = new TreeMap<>();
                if (c.id == null) return m;
                int n = Math.max(c.max - c.min + 1, 1);
                m.put(c.id, new S(c.min <= 0 ? 1.0 / n : 0.0, c.min + (n - 1) / 2.0, Math.max(c.min, 0), c.min + n - 1));
                return m;
            }
            case LIST: {
                if (seen.contains(c.id)) {
                    notes.add("cycle:" + c.id);
                    return new TreeMap<>();
                }
                DropNode target = lists.get(c.id);
                if (target == null) {
                    notes.add("missing:" + c.id);
                    return new TreeMap<>();
                }
                List<String> next = new ArrayList<>(seen);
                next.add(c.id);
                return roll(target, next);
            }
            case ALL:
            case CHOICE:
                break;
            default:
                return new TreeMap<>();
        }
        List<double[]> ps = new ArrayList<>();
        List<Map<String, S>> rolls = new ArrayList<>();
        Map<Integer, Double> counts;
        boolean independent = c.type == DropNode.Type.ALL;
        if (independent) {
            for (DropNode k : c.children) {
                ps.add(new double[] {Math.min(Math.max(k.weight / 100.0, 0.0), 1.0)});
                rolls.add(roll(k, seen));
            }
            counts = passes(c.min, c.max);
        } else {
            double total = 0;
            for (DropNode k : c.children) total += Math.max(k.weight, 0.0);
            if (total > 0) {
                for (DropNode k : c.children) {
                    ps.add(new double[] {Math.max(k.weight, 0.0) / total});
                    rolls.add(roll(k, seen));
                }
            }
            counts = uniform(c.min, c.max);
        }
        Map<String, S> per = combine(ps, rolls, independent);
        int minCount = Integer.MAX_VALUE;
        int maxCount = Integer.MIN_VALUE;
        for (int n : counts.keySet()) {
            minCount = Math.min(minCount, n);
            maxCount = Math.max(maxCount, n);
        }
        Map<String, S> out = new TreeMap<>();
        for (Map.Entry<String, S> e : per.entrySet()) {
            S s = e.getValue();
            double q = 0;
            double meanPasses = 0;
            for (Map.Entry<Integer, Double> n : counts.entrySet()) {
                q += n.getValue() * Math.pow(s.q, n.getKey());
                meanPasses += n.getValue() * n.getKey();
            }
            out.put(e.getKey(), new S(q, meanPasses * s.mean, minCount * s.lo, maxCount * s.hi));
        }
        return out;
    }

    /** The children of one pass (ALL: each included with its chance) or one roll (CHOICE: one picked). */
    private static Map<String, S> combine(List<double[]> ps, List<Map<String, S>> rolls, boolean independent) {
        TreeSet<String> items = new TreeSet<>();
        for (Map<String, S> r : rolls) items.addAll(r.keySet());
        Map<String, S> out = new TreeMap<>();
        for (String item : items) {
            double q = independent ? 1.0 : 0.0;
            double mean = 0;
            int lo = 0;
            boolean loSet = independent;
            int hi = 0;
            for (int k = 0; k < ps.size(); k++) {
                double p = ps.get(k)[0];
                S s = rolls.get(k).get(item);
                if (s == null) s = NONE;
                mean += p * s.mean;
                if (independent) {
                    q *= 1 - p + p * s.q;
                    if (p >= 1) lo += s.lo;
                    if (p > 0) hi += s.hi;
                } else {
                    q += p * s.q;
                    if (p > 0) {
                        lo = loSet ? Math.min(lo, s.lo) : s.lo;
                        loSet = true;
                        hi = Math.max(hi, s.hi);
                    }
                }
            }
            out.put(item, new S(q, mean, lo, hi));
        }
        return out;
    }

    /** Passes for round-half-up of a uniform draw in [lo, hi): {passes: probability}. */
    static Map<Integer, Double> passes(int lo, int hi) {
        Map<Integer, Double> out = new LinkedHashMap<>();
        if (hi <= lo) {
            out.put(lo, 1.0);
            return out;
        }
        double span = hi - lo;
        out.put(lo, 0.5 / span);
        for (int k = lo + 1; k < hi; k++) out.put(k, 1.0 / span);
        out.put(hi, 0.5 / span);
        return out;
    }

    /** Uniform over lo..hi inclusive (hi raised to lo). */
    static Map<Integer, Double> uniform(int lo, int hi) {
        int top = Math.max(hi, lo);
        Map<Integer, Double> out = new LinkedHashMap<>();
        for (int k = lo; k <= top; k++) out.put(k, 1.0 / (top - lo + 1));
        return out;
    }
}
