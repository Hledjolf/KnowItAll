package knowitall.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import knowitall.id.SubjectRef;

/**
 * Interaction knowledge (MODEL.md §3.4): for one subject × action × optional place key × optional drop list, the
 * trials one character has made and what each item turned up. Per tool type, not per tool. Never pooled between
 * characters (decision 7).
 * <p><b>A changed drop list starts fresh</b> (decision 14): the counter carries the hash of the odds it counts, and when
 * the game's no longer match, it goes into the new counter's {@link #past}: never deleted, never in an estimate.
 * <p><b>Bonuses</b> (decision 10): trials under different loot rules and bonuses share the counter, each weighted by
 * the odds in force then against the base odds. Only the difference from 1 is kept, so a counter that never met a
 * rule holds nothing extra. An item only a rule adds has no base odds: it's counted per fingerprint, the plain way.
 */
public final class Counter {
    /**
     * {@code subject|action|place|list}: the counter's key. Actions: harvest, soft, break, break:&lt;tool type&gt;,
     * physics, kill, open, affordance:&lt;rule id&gt;. Place and list may be null (empty in the key).
     */
    public static String key(SubjectRef subject, String action, String place, String list) {
        if (subject == null || action == null || action.isEmpty() || action.indexOf('|') >= 0 || (place != null && place.indexOf('|') >= 0)
            || (list != null && list.indexOf('|') >= 0)) {
            throw new IllegalArgumentException("bad counter key: " + subject + " " + action + " " + place + " " + list);
        }
        return subject.text() + "|" + action + "|" + (place == null ? "" : place) + "|" + (list == null ? "" : list);
    }

    /** What an item turned up as: in how many trials, and how many in all. */
    public static final class Tally {
        public long seen;
        public long total;

        public Tally(long seen, long total) {
            this.seen = seen;
            this.total = total;
        }
    }

    /** Trials under one fingerprint, and the items there that only a rule adds. */
    public static final class Under {
        public long trials;
        public final Map<String, Tally> added = new TreeMap<>();
    }

    /** Fingerprints kept per counter: the most recently met. An older one's trials stay in the totals. */
    public static final int MAX_FINGERPRINTS = 32;

    /** Odds someone told the player, used as a prior worth {@code weight} trials. */
    public static final class Told {
        public final String item;
        public final double odds;
        public final Source source;
        public final double weight;

        public Told(String item, double odds, Source source, double weight) {
            this.item = item;
            this.odds = odds;
            this.source = source;
            this.weight = weight;
        }
    }

    public final SubjectRef subject;
    public final String action;
    /** The place key (a block spawner's tier, for chests), or null. */
    public final String place;
    /** The list that rolled, when it isn't the source's own (a rule swapped it, or a block's state has another); else null. */
    public final String list;
    public final String gameVersion;
    public long trials;
    private final Map<String, Tally> items = new TreeMap<>();
    /** Items dropped that the creature had picked up: never trials. */
    private final Map<String, Long> carried = new TreeMap<>();
    private final List<Told> told = new ArrayList<>();
    /** Per item: the sums of (chance weight - 1) and (mean weight - 1) over the trials. Never shown: it names unseen items. */
    private final Map<String, double[]> drift = new TreeMap<>();
    /** By fingerprint, least recently met first. Trials with no rule in force ({@code ""}) aren't listed. */
    private final Map<String, Under> under = new LinkedHashMap<>();
    /** The odds this counts, as {@code Catalogue.signature} hashes them; null while they aren't known. */
    public String hash;
    /** For chests: the places its trials were made in, with how many in each. */
    private final Map<String, Long> foundIn = new TreeMap<>();
    /** This key's counters under earlier versions of the list, oldest first. */
    private final List<Counter> past = new ArrayList<>();

    public Counter(SubjectRef subject, String action, String place, String list, String gameVersion) {
        key(subject, action, place, list);
        this.subject = subject;
        this.action = action;
        this.place = place;
        this.list = list;
        this.gameVersion = gameVersion;
    }

    public String key() {
        return key(subject, action, place, list);
    }

    /**
     * The counter to use now that the odds behind the key are {@code hash}: this one, or a fresh one holding it as
     * history (or the earlier one that counted these same odds, when the old list came back).
     */
    public Counter under(String hash, String gameVersion) {
        if (hash == null || hash.equals(this.hash)) return this;
        if (this.hash == null && (trials == 0 || this.gameVersion == null || this.gameVersion.equals(gameVersion))) {
            this.hash = hash;
            return this;
        }
        List<Counter> before = new ArrayList<>(past);
        past.clear();
        before.add(this);
        Counter now = null;
        for (Counter c : before) {
            if (hash.equals(c.hash)) now = c;
        }
        if (now == null) {
            now = new Counter(subject, action, place, list, gameVersion);
            now.hash = hash;
        } else {
            before.remove(now);
        }
        now.past.addAll(before);
        return now;
    }

    public List<Counter> past() {
        return Collections.unmodifiableList(past);
    }

    /** For the store. */
    public void putPast(Counter c) {
        past.add(c);
    }

    /** Every trial ever, under this list and the ones before it. */
    public long allTrials() {
        long n = trials;
        for (Counter c : past) n += c.trials;
        return n;
    }

    public void foundIn(String where, long n) {
        Long had = foundIn.get(where);
        foundIn.put(where, (had == null ? 0 : had) + n);
    }

    public Map<String, Long> foundIn() {
        return Collections.unmodifiableMap(foundIn);
    }

    /** One trial: the items it gave (item id → quantity). An item given twice in one trial counts once in {@code seen}. */
    public void trial(Map<String, Long> got) {
        trial(got, "", Collections.<String, double[]>emptyMap(), null);
    }

    /**
     * One trial under the rules and bonuses {@code fingerprint} names ({@code ""} for none).
     *
     * @param weights each base item's {chance weight, mean weight} then; an item not listed weighs 1
     * @param base the items the base odds can give, or null when they aren't known (then every item counts as added)
     */
    public void trial(Map<String, Long> got, String fingerprint, Map<String, double[]> weights, Set<String> base) {
        trials++;
        Under u = null;
        if (!fingerprint.isEmpty()) {
            u = under.remove(fingerprint);
            if (u == null) u = new Under();
            under.put(fingerprint, u);
            u.trials++;
            if (under.size() > MAX_FINGERPRINTS) under.remove(under.keySet().iterator().next());
            for (Map.Entry<String, double[]> w : weights.entrySet()) {
                double c = w.getValue()[0] - 1;
                double m = w.getValue()[1] - 1;
                if (Math.abs(c) < 1e-9 && Math.abs(m) < 1e-9) continue;
                double[] d = drift.get(w.getKey());
                if (d == null) {
                    d = new double[2];
                    drift.put(w.getKey(), d);
                }
                d[0] += c;
                d[1] += m;
            }
        }
        for (Map.Entry<String, Long> e : new TreeMap<>(got).entrySet()) {
            if (e.getValue() <= 0) continue;
            count(items, e.getKey(), e.getValue());
            if (u != null && (base == null || !base.contains(e.getKey()))) count(u.added, e.getKey(), e.getValue());
        }
    }

    private static void count(Map<String, Tally> in, String item, long quantity) {
        Tally t = in.get(item);
        if (t == null) {
            t = new Tally(0, 0);
            in.put(item, t);
        }
        t.seen++;
        t.total += quantity;
    }

    public void carried(String item, long quantity) {
        Long c = carried.get(item);
        carried.put(item, (c == null ? 0 : c) + quantity);
    }

    public void told(Told t) {
        told.add(t);
    }

    /**
     * Takes out some items, and what some sources told, as if they had never turned up and never spoken. The trials stay:
     * they were made. Returns whether anything went.
     */
    public boolean forget(Predicate<String> item, Predicate<Source> from) {
        boolean any = items.keySet().removeIf(item);
        any |= carried.keySet().removeIf(item);
        any |= drift.keySet().removeIf(item);
        any |= told.removeIf(t -> item.test(t.item) || from.test(t.source));
        for (Under u : under.values()) any |= u.added.keySet().removeIf(item);
        for (Counter c : past) any |= c.forget(item, from);
        return any;
    }

    /** Nothing turned up, under this list or the ones before it, and nobody told of anything. */
    public boolean empty() {
        if (!items.isEmpty() || !told.isEmpty() || !carried.isEmpty()) return false;
        for (Counter c : past) {
            if (!c.empty()) return false;
        }
        return true;
    }

    public Map<String, Tally> items() {
        return Collections.unmodifiableMap(items);
    }

    public Map<String, Long> carriedItems() {
        return Collections.unmodifiableMap(carried);
    }

    public List<Told> toldOdds() {
        return Collections.unmodifiableList(told);
    }

    /** For the store. */
    public void putTally(String item, Tally t) {
        items.put(item, t);
    }

    /** For the store: per item, {sum of (chance weight - 1), sum of (mean weight - 1)}. */
    public Map<String, double[]> drifts() {
        return Collections.unmodifiableMap(drift);
    }

    public void putDrift(String item, double chance, double mean) {
        drift.put(item, new double[] {chance, mean});
    }

    /** Trials by the fingerprint they were made under, least recently met first. */
    public Map<String, Under> fingerprints() {
        return Collections.unmodifiableMap(under);
    }

    public void putUnder(String fingerprint, Under u) {
        under.put(fingerprint, u);
    }

    /** Whether a rule adds the item (it has no base odds here): its odds are per fingerprint. */
    public boolean added(String item) {
        for (Under u : under.values()) {
            if (u.added.containsKey(item)) return true;
        }
        return false;
    }

    /** The believed chance of an item a rule adds, under one fingerprint: null with no trials under it. */
    public Double addedChance(String item, String fingerprint) {
        Under u = under.get(fingerprint);
        if (u == null || u.trials <= 0) return null;
        Tally t = u.added.get(item);
        return ((t == null ? 0 : t.seen) + 0.5) / (u.trials + 1);
    }

    private double weightSum(String item, int which) {
        double[] d = drift.get(item);
        return Math.max(0, trials + (d == null ? 0 : d[which]));
    }

    /** The believed base chance: {@link #believedChance(String, double)} with no bonus now. */
    public Double believedChance(String item) {
        return believedChance(item, 1);
    }

    /**
     * The believed chance that a trial gives {@code item} now (INTERACTIONS-AND-DROPS.md §2): (seen + 0.5) / (sum of
     * chance weights + 1), times the weight now, at most 1. Odds the player was told stand in for the half-a-trial
     * prior, at their own weight. Null with neither trials nor told odds.
     */
    public Double believedChance(String item, double weightNow) {
        double hits = 0;
        double prior = 0;
        for (Told p : told) {
            if (!p.item.equals(item)) continue;
            hits += p.odds * p.weight;
            prior += p.weight;
        }
        if (trials <= 0 && prior <= 0) return null;
        if (prior <= 0) {
            hits = 0.5;
            prior = 1;
        }
        Tally t = items.get(item);
        if (t != null) hits += t.seen;
        return Math.min(1, Math.min(1, hits / (weightSum(item, 0) + prior)) * Math.max(0, weightNow));
    }

    /** The believed mean count per trial now: items counted / sum of mean weights, times the weight now. Null with no trials to go on. */
    public Double believedMean(String item, double weightNow) {
        double n = weightSum(item, 1);
        Tally t = items.get(item);
        return n <= 1e-9 ? null : (t == null ? 0 : t.total) / n * Math.max(0, weightNow);
    }
}
