package knowitall.engine;

import hledjolf.knowitall.api.Answer;
import hledjolf.knowitall.api.BeliefView;
import hledjolf.knowitall.api.CollectionView;
import hledjolf.knowitall.api.EntryView;
import hledjolf.knowitall.api.Filter;
import hledjolf.knowitall.api.KnowItAll;
import hledjolf.knowitall.api.KnownSource;
import hledjolf.knowitall.api.Listener;
import hledjolf.knowitall.api.Position;
import hledjolf.knowitall.api.Result;
import hledjolf.knowitall.api.SubjectProvider;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import knowitall.catalogue.Catalogue;
import knowitall.catalogue.CatalogueItem;
import knowitall.catalogue.Route;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.json.Json;
import knowitall.json.Obj;
import knowitall.model.Belief;
import knowitall.model.Change;
import knowitall.model.Counter;
import knowitall.model.Display;
import knowitall.model.Entry;
import knowitall.model.Forgotten;
import knowitall.model.Identity;
import knowitall.model.NameEntry;
import knowitall.model.PlayerKnowledge;
import knowitall.model.Source;
import knowitall.model.SourceType;
import knowitall.model.State;
import knowitall.model.Subject;
import knowitall.model.SubjectStatus;
import knowitall.model.Time;
import knowitall.odds.ItemOdds;
import knowitall.odds.RuledOdds;
import knowitall.store.Store;

/**
 * The knowitall.api contract over one world's store (CONTRACT.md §3–§5). Single-threaded: the adapter holds one lock
 * around it and refuses calls from other threads. Plus the adapter's own entry points for what it observes
 * ({@link #observeYield}, {@link #observeOpened}) and imports ({@link #learnAs}).
 */
public final class Knowledge implements KnowItAll {
    public static final String SELF = "Hledjolf:KnowItAll";
    /** Fact keys for a source of an item the player learned: {@code source:<from>|<action>}. */
    static final String SOURCE_FACT = "source:";
    /** The people a creature belongs to ({@code people:...}): true from the catalogue, and believed once the player meets one. */
    public static final String MEMBER_OF = "member_of";
    /**
     * A creature's heading on the Creatures tab (FIELD-NOTES-UI.md, "Creatures and Peoples"): the game's own grouping of its
     * role, from the folder its role file is in, or what a sidecar gives a creature of its own.
     */
    public static final String HEADING = "heading";

    private final Store store;
    private final Catalogue catalogue;
    private final Ports ports;
    private final Map<String, SubjectProvider> providers = new TreeMap<>();
    private final Map<String, List<Listener>> listeners = new TreeMap<>();
    /** Declared sources by item ref text: from sidecars (CONTRACT.md §6, {@code sources}). */
    private final Map<String, List<Declared>> declared = new TreeMap<>();
    /** Subjects' names, and what players know of them (CONTRACT.md §12.7). */
    private final NameHistory nameHistory = new NameHistory(this);
    private boolean revealing;

    /** A source a mod declared: hidden until the player learns it. */
    public static final class Declared {
        public final SubjectRef item;
        public final SubjectRef from;
        public final String action;
        public final String method;
        /** Told odds, or negative. */
        public final double odds;
        public final String owner;

        public Declared(SubjectRef item, SubjectRef from, String action, String method, double odds, String owner) {
            this.item = item;
            this.from = from;
            this.action = action;
            this.method = method;
            this.odds = odds;
            this.owner = owner;
        }
    }

    public Knowledge(Store store, Catalogue catalogue, Ports ports) {
        this.store = store;
        this.catalogue = catalogue;
        this.ports = ports;
        store.onLoad(this::freshen);
    }

    /** A player loaded after an update: counters whose drop list the game changed start fresh (decision 14). */
    private void freshen(PlayerKnowledge p) {
        if (catalogue == null) return;
        for (Counter c : new ArrayList<>(p.counters().values())) {
            String had = c.hash;
            Counter now = c.under(catalogue.signature(c.subject, c.action, c.list), catalogue.gameVersion);
            if (now != c || (had == null) != (now.hash == null)) store.saveCounter(p.player, now);
        }
    }

    public Store store() {
        return store;
    }

    public void log(String message) {
        ports.log(message);
    }

    /** Whether a condition (CommandDeck's JSON) holds for a player. */
    public boolean holds(String player, String conditionJson) {
        return "TRUE".equals(ports.evaluate(player, conditionJson));
    }

    /** The port's clock. */
    public Time now() {
        return ports.now();
    }

    @Override
    public String apiVersion() {
        return VERSION;
    }

    // ------------------------------------------------------------------ resolving

    private static Result refused(String reason, String detail) {
        return Result.refused(reason, detail);
    }

    /** The subject a text reference names, or a refusal. */
    private Object resolve(String text) {
        SubjectRef ref = SubjectRef.parse(text);
        if (ref == null) return refused("invalid", "not a subject reference: " + text);
        Subject s = store.subject(ref);
        if (s == null && ports.discover(ref)) s = store.subject(ref);
        if (s == null) {
            String owner = ref.owner();
            if (owner != null && !ports.installed(owner)) {
                ports.log("skipped " + text + ": " + owner + " isn't installed");
                return refused("dormant", owner + " isn't installed");
            }
            return refused("unknown_subject", text);
        }
        if (s.status() == SubjectStatus.DORMANT) return refused("dormant", text + " is dormant");
        return s;
    }

    private static Source source(hledjolf.knowitall.api.Source s, Time at, boolean internal) {
        if (s == null) return null;
        SourceType t = SourceType.of(s.type);
        if (t == null) return null;
        if (!internal && (t == SourceType.WORLD || t == SourceType.OPERATOR)) return null;
        if (!Source.validTrust(s.trust)) return null;
        return new Source(t, s.id, s.trust, at);
    }

    /** JSON-level values only; Integer becomes Long. Null when the value isn't one. */
    static Object value(Object v) {
        if (v instanceof Integer || v instanceof Short || v instanceof Byte) return ((Number) v).longValue();
        if (v instanceof Float) return ((Float) v).doubleValue();
        if (v instanceof Boolean || v instanceof Long || v instanceof Double || v instanceof String) return v;
        if (v instanceof Map || v instanceof List) {
            try {
                return Json.parse(Json.write(v));
            } catch (RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ views

    private BeliefView view(String fact, Belief b, Subject s) {
        List<String> types = new ArrayList<>();
        for (Belief.Said x : b.said()) {
            if (!types.contains(x.source.type.text())) types.add(x.source.type.text());
        }
        Object truth = s == null || NameHistory.bookkeeping(fact) ? null : s.fact(fact);
        boolean stale = truth != null && !same(b.value(), truth);
        if (s != null && fact.equals(NameHistory.FACT) && b.value() instanceof String) {
            NameEntry n = s.nameEntry((String) b.value()); // the name they know it by isn't its name now
            stale = n != null && !n.current();
        }
        return new BeliefView(fact, b.value(), b.confidence(), b.firstHand(), b.corroboration(), Collections.unmodifiableList(types), stale,
            b.contradicted());
    }

    private EntryView view(Entry e, double distance) {
        Subject s = store.subject(e.subject);
        Map<String, BeliefView> beliefs = new LinkedHashMap<>();
        for (Map.Entry<String, Belief> b : e.beliefs().entrySet()) beliefs.put(b.getKey(), view(b.getKey(), b.getValue(), s));
        List<String> tags = new ArrayList<>();
        for (Entry.Tag t : e.tags()) tags.add(t.owner + " " + t.tag);
        long tick = e.firstLearned == null ? 0 : e.firstLearned.tick;
        long wall = e.firstLearned == null ? 0 : e.firstLearned.wall;
        return new EntryView(e.subject.text(), e.identity.text(), e.hint, e.display.text(), Collections.unmodifiableMap(beliefs),
            Collections.unmodifiableList(tags), tick, wall, distance);
    }

    static boolean same(Object a, Object b) {
        if (a == null || b == null) return a == b;
        if (a instanceof Number && b instanceof Number) return ((Number) a).doubleValue() == ((Number) b).doubleValue();
        return a.equals(b);
    }

    private static boolean truthy(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean) return (Boolean) v;
        return true;
    }

    // ------------------------------------------------------------------ queries

    @Override
    public Answer knows(String player, String subject, String fact, double minConfidence) {
        Object r = resolve(subject);
        if (!(r instanceof Subject)) return Answer.UNKNOWN;
        Entry e = store.player(player).entry(((Subject) r).ref);
        if (e == null || e.identity != Identity.KNOWN) return Answer.FALSE;
        String f = fact == null ? "exists" : fact;
        Belief b = e.belief(f);
        if (b == null) return Answer.of(f.equals("exists") && minConfidence <= 0);
        return Answer.of(truthy(b.value()) && b.confidence() >= minConfidence);
    }

    /** Whether the player knows that name of the subject (an entry's id), as its name now or a former one. */
    public Answer knowsName(String player, String subject, String id) {
        Object r = resolve(subject);
        if (!(r instanceof Subject)) return Answer.UNKNOWN;
        return Answer.of(nameHistory.knowsName(player, ((Subject) r).ref, id));
    }

    /** {@link #knows} with a first-hand requirement (the {@code knowitall.knows} condition's {@code firstHand}). */
    public Answer knowsFirstHand(String player, String subject, String fact, double minConfidence) {
        Answer a = knows(player, subject, fact, minConfidence);
        if (a != Answer.TRUE) return a;
        Entry e = store.player(player).entry(SubjectRef.parse(subject));
        Belief b = e.belief(fact == null ? "exists" : fact);
        if (b == null) {
            for (Belief x : e.beliefs().values()) {
                if (x.firstHand()) return Answer.TRUE;
            }
            return Answer.FALSE;
        }
        return Answer.of(b.firstHand());
    }

    @Override
    public BeliefView belief(String player, String subject, String fact) {
        Object r = resolve(subject);
        if (!(r instanceof Subject)) return null;
        Entry e = store.player(player).entry(((Subject) r).ref);
        Belief b = e == null || fact == null ? null : e.belief(fact);
        return b == null ? null : view(fact, b, (Subject) r);
    }

    @Override
    public EntryView entry(String player, String subject) {
        SubjectRef ref = SubjectRef.parse(subject);
        Entry e = ref == null ? null : store.player(player).entry(ref);
        return e == null ? null : view(e, -1);
    }

    @Override
    public List<EntryView> find(String player, Filter f) {
        Filter filter = f == null ? new Filter() : f;
        Kind kind = filter.kind == null ? null : Kind.of(filter.kind);
        List<Entry> hits = new ArrayList<>();
        for (Entry e : store.player(player).entries().values()) {
            if (filter.kind != null && e.subject.kind() != kind) continue;
            if (filter.fact != null && e.belief(filter.fact) == null) continue;
            if (filter.displays != null && !filter.displays.contains(e.display.text())) continue;
            if (filter.tag != null) {
                boolean has = false;
                for (Entry.Tag t : e.tags()) has |= t.tag.equals(filter.tag);
                if (!has) continue;
            }
            hits.add(e);
        }
        Collections.sort(hits, (a, b) -> {
            long ta = a.firstLearned == null ? 0 : a.firstLearned.wall;
            long tb = b.firstLearned == null ? 0 : b.firstLearned.wall;
            return ta != tb ? Long.compare(ta, tb) : a.subject.compareTo(b.subject);
        });
        List<EntryView> out = new ArrayList<>();
        for (Entry e : hits) {
            if (out.size() >= Math.max(filter.limit, 0)) break;
            out.add(view(e, -1));
        }
        return out;
    }

    @Override
    public List<EntryView> nearby(String player, Position at, double radius, String kindText, String thresholdFact, double atLeast) {
        Kind kind = Kind.of(kindText == null ? "place" : kindText);
        List<Object[]> hits = new ArrayList<>();
        if (at == null || kind == null) return new ArrayList<>();
        for (Entry e : store.player(player).entries().values()) {
            if (e.subject.kind() != kind || e.identity != Identity.KNOWN) continue;
            Belief loc = e.belief("located");
            Map<String, Object> p = loc == null ? null : Obj.map(loc.value());
            if (p == null || !String.valueOf(at.world).equals(Obj.str(p, "world"))) continue;
            double dx = Obj.num(p, "x", 0) - at.x;
            double dy = Obj.num(p, "y", 0) - at.y;
            double dz = Obj.num(p, "z", 0) - at.z;
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (d > radius) continue;
            if (thresholdFact != null) {
                Belief tb = e.belief(thresholdFact);
                Object v = tb != null ? tb.value() : null;
                if (v == null) {
                    Subject s = store.subject(e.subject);
                    v = s == null ? null : s.fact(thresholdFact);
                }
                if (!(v instanceof Number) || ((Number) v).doubleValue() < atLeast) continue;
            }
            hits.add(new Object[] {e, d});
        }
        Collections.sort(hits, (a, b) -> {
            int c = Double.compare((Double) a[1], (Double) b[1]);
            return c != 0 ? c : ((Entry) a[0]).subject.compareTo(((Entry) b[0]).subject);
        });
        List<EntryView> out = new ArrayList<>();
        for (Object[] h : hits) out.add(view((Entry) h[0], (Double) h[1]));
        return out;
    }

    @Override
    public List<KnownSource> knownSources(String player, String itemOrBlock) {
        SubjectRef ref = SubjectRef.parse(itemOrBlock);
        List<KnownSource> out = new ArrayList<>();
        if (ref == null) return out;
        String item = ref.id();
        PlayerKnowledge k = store.player(player);
        Map<String, Believed> best = new LinkedHashMap<>();
        for (Counter c : k.counters().values()) {
            Counter.Tally t = c.items().get(item);
            boolean seen = t != null && t.seen > 0;
            if (seen || toldOf(c, item)) better(best, player, c, item, seen);
        }
        for (Believed x : best.values()) out.add(x.source);
        for (SubjectRef itemRef : itemRefs(ref)) {
            Entry e = k.entry(itemRef);
            if (e == null) continue;
            for (Map.Entry<String, Belief> b : e.beliefs().entrySet()) {
                if (!b.getKey().startsWith(SOURCE_FACT) || !truthy(b.getValue().value())) continue;
                String rest = b.getKey().substring(SOURCE_FACT.length());
                int bar = rest.lastIndexOf('|');
                if (bar < 0) continue;
                String from = rest.substring(0, bar);
                String action = rest.substring(bar + 1);
                if (already(out, from, action)) continue;
                Declared d = declaredFor(itemRef, from, action);
                out.add(new KnownSource(from, action, item, d == null || d.odds < 0 ? -1 : d.odds, 0, d == null ? "told" : "declared", d == null ? null : d.method));
            }
        }
        return out;
    }

    /** One counter's answer for an item, and whether the list it counts is the one in force. */
    private static final class Believed {
        final KnownSource source;
        final Counter counter;
        final boolean inForce;

        Believed(KnownSource source, Counter counter, boolean inForce) {
            this.source = source;
            this.counter = counter;
            this.inForce = inForce;
        }
    }

    private static boolean toldOf(Counter c, String item) {
        for (Counter.Told t : c.toldOdds()) {
            if (t.item.equals(item)) return true;
        }
        return false;
    }

    /**
     * Keeps one answer per source, action, place and item: the counter of the list in force now, else the one with the
     * most trials. (A source whose list a rule swaps has a counter for each list the player met.)
     */
    private void better(Map<String, Believed> best, String player, Counter c, String item, boolean seen) {
        Route r = route(c.subject, c.action);
        String own = r == null ? null : r.listId;
        RuledOdds now = ports.oddsNow(player, c.subject, c.action, own);
        String counted = c.list != null ? c.list : own;
        boolean inForce = now == null || now.list == null ? c.list == null : now.list.equals(counted);
        // A list not in force keeps its own odds: what the player believes doesn't know the list was swapped.
        Double p = chance(c, item, inForce ? now : null);
        KnownSource x = new KnownSource(c.subject.text(), c.action, item, p == null ? -1 : p, c.trials, seen ? "experience" : "told", null);
        String key = Counter.key(c.subject, c.action, c.place, null) + "|" + item;
        Believed had = best.get(key);
        if (had == null || (inForce != had.inForce ? inForce : x.trials > had.source.trials)) best.put(key, new Believed(x, c, inForce));
    }

    private Route route(SubjectRef subject, String action) {
        return catalogue == null ? null : catalogue.route(subject, action);
    }

    /** The believed chance of an item by one counter, under the odds in force now (null: no bonus to apply). */
    private Double chance(Counter c, String item, RuledOdds now) {
        if (now == null) {
            if (!c.added(item)) return c.believedChance(item);
            // Only a rule adds it, and what's in force can't be told: as it was when last met.
            Double last = null;
            for (Map.Entry<String, Counter.Under> u : c.fingerprints().entrySet()) {
                if (u.getValue().added.containsKey(item)) last = c.addedChance(item, u.getKey());
            }
            return last;
        }
        if (c.added(item)) {
            Double p = c.addedChance(item, now.fingerprint);
            if (p != null) return p;
            ItemOdds o = now.items.get(item);
            return o == null || o.chance <= 0 ? Double.valueOf(0) : null; // it can drop, but not tried under these rules
        }
        if (now.fingerprint.isEmpty()) return c.believedChance(item);
        double[] w = weights(c.subject, c.action, c.list, now).get(item);
        return c.believedChance(item, w == null ? 1 : w[0]);
    }

    /**
     * Each base item's weights under the odds in force: of the list rolled, or of a block's own item when it rolls
     * none (CommandDeck's odds cover that from 1.4.2, so a gate or bonus on it shows there).
     */
    private Map<String, double[]> weights(SubjectRef subject, String action, String list, RuledOdds odds) {
        Route r = route(subject, action);
        String rolled = list != null ? list : r == null ? null : r.listId;
        Map<String, ItemOdds> base = null;
        if (catalogue != null && rolled != null) {
            base = catalogue.listOdds(rolled);
        } else if (catalogue != null && r != null && r.item != null) {
            base = new TreeMap<>();
            for (ItemOdds o : catalogue.trueOdds(r)) base.put(o.item, o);
        }
        Map<String, double[]> out = new TreeMap<>();
        if (base != null && odds != null && java.util.Objects.equals(rolled, odds.list)) out.putAll(odds.weights(base));
        return out;
    }

    /** The items the base odds can give, or null when they aren't known (another mod's list, no such route). */
    private TreeSet<String> baseItems(SubjectRef subject, String action, String list) {
        if (catalogue == null) return null;
        Iterable<ItemOdds> odds;
        if (list == null) {
            Route r = route(subject, action);
            if (r == null) return null;
            odds = catalogue.trueOdds(r);
        } else {
            Map<String, ItemOdds> base = catalogue.listOdds(list);
            if (base == null) return null;
            odds = base.values();
        }
        TreeSet<String> out = new TreeSet<>();
        for (ItemOdds o : odds) {
            if (o.chance > 0) out.add(o.item);
        }
        return out;
    }

    /** The player's own bonus on how much this subject gives by this action now, as a fraction; 0 for none. */
    public double bonusNow(String player, SubjectRef subject, String action) {
        Route r = route(subject, action);
        return ports.bonusNow(player, subject, action, r == null ? null : r.listId);
    }

    /** An item and the block of the same id (a block's own item), both as refs. */
    private static List<SubjectRef> itemRefs(SubjectRef ref) {
        List<SubjectRef> l = new ArrayList<>();
        l.add(new SubjectRef(Kind.ITEM, ref.id()));
        if (ref.kind() != Kind.ITEM) l.add(ref);
        return l;
    }

    private static boolean already(List<KnownSource> l, String from, String action) {
        for (KnownSource s : l) {
            if (s.from.equals(from) && s.action.equals(action)) return true;
        }
        return false;
    }

    private Declared declaredFor(SubjectRef item, String from, String action) {
        List<Declared> l = declared.get(item.text());
        if (l == null) return null;
        for (Declared d : l) {
            if (d.from.text().equals(from) && d.action.equals(action)) return d;
        }
        return null;
    }

    @Override
    public List<KnownSource> knownYields(String player, String subject) {
        SubjectRef ref = SubjectRef.parse(subject);
        List<KnownSource> out = new ArrayList<>();
        if (ref == null) return out;
        for (Yield y : yields(player, ref)) out.add(y.source);
        return out;
    }

    /** One thing a subject gives, as the player knows it, and the counter that says so (null when they were only told). */
    public static final class Yield {
        public final KnownSource source;
        public final Counter counter;

        Yield(KnownSource source, Counter counter) {
            this.source = source;
            this.counter = counter;
        }
    }

    /** What a subject gives, as the player knows it: an answer per action, place and item. */
    public List<Yield> yields(String player, SubjectRef ref) {
        List<Yield> out = new ArrayList<>();
        PlayerKnowledge k = store.player(player);
        Map<String, Believed> best = new LinkedHashMap<>();
        for (Counter c : k.counters().values()) {
            if (!c.subject.equals(ref)) continue;
            for (String item : c.items().keySet()) better(best, player, c, item, true);
            for (Counter.Told t : c.toldOdds()) {
                if (!c.items().containsKey(t.item)) better(best, player, c, t.item, false);
            }
        }
        for (Believed x : best.values()) out.add(new Yield(x.source, x.counter));
        String prefix = SOURCE_FACT + ref.text() + "|";
        for (Entry e : k.entries().values()) {
            for (Map.Entry<String, Belief> b : e.beliefs().entrySet()) {
                if (!b.getKey().startsWith(prefix) || !truthy(b.getValue().value())) continue;
                String action = b.getKey().substring(prefix.length());
                boolean dup = false;
                for (Yield y : out) dup |= y.source.action.equals(action) && y.source.item.equals(e.subject.id());
                if (dup) continue;
                Declared d = declaredFor(e.subject, ref.text(), action);
                out.add(new Yield(new KnownSource(ref.text(), action, e.subject.id(), d == null || d.odds < 0 ? -1 : d.odds, 0,
                    d == null ? "told" : "declared", d == null ? null : d.method), null));
            }
        }
        return out;
    }

    /**
     * The player's knowledge holds the edge "this source gives this item" (by that action, if given), from any source
     * type: their own counter saw it, a book told its odds, or a belief says it came from there (CONTRACT.md §5,
     * {@code knowitall.knows_yield}). {@code item} is an item reference or a bare (or game-prefixed) item id.
     */
    public boolean knowsYield(String player, SubjectRef source, String item, String action) {
        SubjectRef ir = SubjectRef.parse(item);
        if (ir == null) {
            try {
                ir = new SubjectRef(Kind.ITEM, item);
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        String id = ir.id();
        PlayerKnowledge k = store.player(player);
        for (Counter c : k.counters().values()) {
            if (!c.subject.equals(source) || (action != null && !action.equals(c.action))) continue;
            Counter.Tally t = c.items().get(id);
            if (t != null && t.seen > 0) return true;
            for (Counter.Told told : c.toldOdds()) {
                if (told.item.equals(id)) return true;
            }
        }
        String prefix = SOURCE_FACT + source.text() + "|";
        for (SubjectRef r : itemRefs(ir)) {
            Entry e = k.entry(r);
            if (e == null) continue;
            for (Map.Entry<String, Belief> b : e.beliefs().entrySet()) {
                if (!b.getKey().startsWith(prefix) || !truthy(b.getValue().value())) continue;
                if (action == null || b.getKey().substring(prefix.length()).equals(action)) return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ collections

    /** A set's members as they stand in the live catalogue and the store, present ones only, in ref order. */
    public List<SubjectRef> members(Subject set) {
        if (set.set == null || set != store.subject(set.ref)) return workOutMembers(set);
        freshSets();
        List<SubjectRef> l = memberLists.get(set.ref);
        if (l == null) {
            l = Collections.unmodifiableList(workOutMembers(set));
            memberLists.put(set.ref, l);
        }
        return l;
    }

    /**
     * The present sets and their members, kept until a subject is added or changed. A route learned while the game runs
     * changes only the sets made of what something drops.
     */
    private List<Subject> sets = Collections.emptyList();
    private final Map<SubjectRef, List<SubjectRef>> memberLists = new TreeMap<>();
    private long setsAt = -1;
    private int routesAt;
    /** Goes up when the sets or their members may have changed: every reveal rule is then asked once more. */
    private long setsEpoch;

    private List<Subject> freshSets() {
        int routes = catalogue == null ? 0 : catalogue.routesAdded();
        if (store.version() != setsAt) {
            setsAt = store.version();
            memberLists.clear();
            List<Subject> now = new ArrayList<>();
            for (Subject s : store.subjects()) {
                if (s.set != null && s.status() == SubjectStatus.PRESENT) now.add(s);
            }
            sets = Collections.unmodifiableList(now);
            setsMoved();
        } else if (routes != routesAt) {
            boolean moved = false;
            for (Subject s : sets) {
                Map<String, Object> from = Obj.map(s.set, "membersFrom");
                if (from == null || from.get("drops-of") == null) continue;
                memberLists.remove(s.ref);
                moved = true;
            }
            if (moved) setsMoved();
        }
        routesAt = routes;
        return sets;
    }

    private void setsMoved() {
        reveals = null;
        listedIn = null;
        setsEpoch++;
    }

    /** {@code Seeing.UnknownMembers}: off, revealing a collection makes no ??? of the members a player doesn't know. */
    public boolean unknownMembers = true;
    private boolean easyMode;

    /**
     * {@code Seeing.EasyMode}: every collection players could be shown (one with a rule for showing it, in the journal)
     * shows, with its size, the next time each learns something. Turned off, what was shown stays shown.
     */
    public void easyMode(boolean on) {
        if (on == easyMode) return;
        easyMode = on;
        setsMoved();
    }

    /** Works out what's otherwise worked out when first needed, so a player's first drop doesn't wait for it. Call once the sets are loaded. */
    public void ready() {
        index();
        reveals();
    }

    /** Which sets list a subject, and which hold it either way (listed, or worked out from {@code membersFrom}); null until needed. */
    private Map<SubjectRef, List<Subject>> listedIn;
    private Map<SubjectRef, List<Subject>> heldIn;

    private void index() {
        List<Subject> now = freshSets();
        if (listedIn != null) return;
        Map<SubjectRef, List<Subject>> listed = new TreeMap<>();
        Map<SubjectRef, List<Subject>> held = new TreeMap<>();
        for (Subject s : now) {
            for (Object o : Obj.list(s.set, "members")) {
                SubjectRef r = o instanceof String ? SubjectRef.parse((String) o) : null;
                if (r == null) continue;
                hold(listed, r, s);
                hold(held, r, s);
            }
        }
        for (Subject s : now) {
            if (Obj.map(s.set, "membersFrom") == null) continue;
            for (SubjectRef r : members(s)) hold(held, r, s);
        }
        listedIn = listed;
        heldIn = held;
    }

    private static void hold(Map<SubjectRef, List<Subject>> in, SubjectRef member, Subject set) {
        List<Subject> l = in.get(member);
        if (l == null) {
            l = new ArrayList<>();
            in.put(member, l);
        }
        if (!l.contains(set)) l.add(set);
    }

    private static List<Subject> in(Map<SubjectRef, List<Subject>> m, SubjectRef member) {
        List<Subject> l = m.get(member);
        return l == null ? Collections.<Subject>emptyList() : Collections.unmodifiableList(l);
    }

    /**
     * Whether a set has this member, the same as looking in {@link #members}, but without working the sets out again
     * after a new place: a condition asked every moment has a millisecond or two to answer in.
     */
    public boolean holds(Subject set, SubjectRef ref) {
        if (set == null || set.set == null || !present(ref)) return false;
        for (Object o : Obj.list(set.set, "members")) {
            if (o instanceof String && ref.equals(SubjectRef.parse((String) o))) return true;
        }
        Map<String, Object> from = Obj.map(set.set, "membersFrom");
        if (from == null) return false;
        String match = Obj.str(from, "match");
        if (match != null && ref.kind() == Kind.of(Obj.str(from, "kind", "")) && glob(match, ref.id())) return true;
        // What drops from something is worked out from its loot, and kept.
        return ref.kind() == Kind.ITEM && from.get("drops-of") != null && members(set).contains(ref);
    }

    private List<SubjectRef> workOutMembers(Subject set) {
        TreeSet<SubjectRef> out = new TreeSet<>();
        Map<String, Object> def = set.set;
        if (def == null) return new ArrayList<>();
        for (Object o : Obj.list(def, "members")) {
            SubjectRef r = o instanceof String ? SubjectRef.parse((String) o) : null;
            if (r != null && present(r)) out.add(r);
        }
        Map<String, Object> from = Obj.map(def, "membersFrom");
        if (from != null) {
            for (Object o : Obj.list(from, "drops-of")) {
                SubjectRef src = o instanceof String ? SubjectRef.parse((String) o) : null;
                if (src == null || catalogue == null) continue;
                for (Route r : catalogue.routes(src)) {
                    for (ItemOdds io : catalogue.trueOdds(r)) {
                        SubjectRef item = new SubjectRef(Kind.ITEM, io.item);
                        if (io.chance > 0 && present(item)) out.add(item);
                    }
                }
            }
            Kind kind = Kind.of(Obj.str(from, "kind", ""));
            String match = Obj.str(from, "match");
            if (kind != null && match != null) {
                for (Subject s : store.subjects()) {
                    if (s.ref.kind() == kind && s.status() == SubjectStatus.PRESENT && glob(match, s.ref.id())) out.add(s.ref);
                }
            }
        }
        return new ArrayList<>(out);
    }

    private boolean present(SubjectRef r) {
        Subject s = store.subject(r);
        return s != null && s.status() == SubjectStatus.PRESENT;
    }

    /** {@code *} matches any run of characters; nothing else is special. */
    public static boolean glob(String pattern, String text) {
        int p = 0;
        int t = 0;
        int star = -1;
        int mark = 0;
        while (t < text.length()) {
            if (p < pattern.length() && pattern.charAt(p) != '*' && pattern.charAt(p) == text.charAt(t)) {
                p++;
                t++;
            } else if (p < pattern.length() && pattern.charAt(p) == '*') {
                star = p++;
                mark = t;
            } else if (star >= 0) {
                p = star + 1;
                t = ++mark;
            } else {
                return false;
            }
        }
        while (p < pattern.length() && pattern.charAt(p) == '*') p++;
        return p == pattern.length();
    }

    /** The fact that marks a member collected, by the set's {@code collectedBy}. */
    public static String collectedFact(String collectedBy) {
        if ("visit".equals(collectedBy)) return "visited";
        if ("read".equals(collectedBy)) return "learned";
        if ("learn".equals(collectedBy) || "complete".equals(collectedBy)) return "known";
        return "encountered"; // pickup, kill, see
    }

    /** Nesting deeper than this is treated as a loop and goes no further. */
    static final int MAX_DEPTH = 16;

    private static boolean flag(Map<String, Object> def, String key) {
        return def != null && Boolean.TRUE.equals(def.get(key));
    }

    /**
     * Whether the player has collected one member of a set (format 1.1, CONTRACT.md §10): they know what it is, and
     * by the set's {@code collectedBy} a member set is complete, a lore or tune member is known, anything else carries
     * the set's collecting fact ({@code know}: knowing of it is enough).
     */
    public boolean isCollected(String player, Subject set, SubjectRef member) {
        return isCollected(player, set, member, 0);
    }

    private boolean isCollected(String player, Subject set, SubjectRef member, int depth) {
        Entry e = store.player(player).entry(member);
        if (member.kind() == Kind.SET) {
            Subject ms = store.subject(member);
            if (ms != null && ms.set != null) return isComplete(player, ms, depth + 1);
        }
        if (e == null || e.identity != Identity.KNOWN) return false;
        String by = Obj.str(set.set, "collectedBy", "pickup");
        if (by.equals("know")) return true; // known of, met or told of
        String fact = member.kind() == Kind.LORE || member.kind() == Kind.TUNE ? "known" : collectedFact(by);
        if (("learn".equals(by) || "complete".equals(by)) && fact.equals("known") && member.kind() != Kind.LORE && member.kind() != Kind.TUNE) fact = "encountered";
        Belief b = e.belief(fact);
        return b != null && truthy(b.value());
    }

    /** A set is complete when it has members and the player has collected every one (nested sets: each complete). */
    public boolean isComplete(String player, Subject set) {
        return isComplete(player, set, 0);
    }

    private boolean isComplete(String player, Subject set, int depth) {
        if (depth > MAX_DEPTH || set.set == null) return false;
        List<SubjectRef> members = members(set);
        if (members.isEmpty()) return false;
        for (SubjectRef m : members) {
            if (!isCollected(player, set, m, depth)) return false;
        }
        return true;
    }

    /**
     * The leaves under a set, through every nested set (lines and tunes, for {@code progress: deep}), each with the
     * set that holds it directly, in member order, each leaf once.
     */
    public Map<SubjectRef, Subject> leaves(Subject set) {
        Map<SubjectRef, Subject> out = new LinkedHashMap<>();
        leaves(set, out, 0);
        return out;
    }

    private void leaves(Subject set, Map<SubjectRef, Subject> out, int depth) {
        if (depth > MAX_DEPTH || set.set == null) return;
        for (SubjectRef m : members(set)) {
            Subject ms = m.kind() == Kind.SET ? store.subject(m) : null;
            if (ms != null && ms.set != null) leaves(ms, out, depth + 1);
            else if (!out.containsKey(m)) out.put(m, set);
        }
    }

    /** Whether progress counts the leaves through every level ({@code progress: deep}). */
    public static boolean deep(Subject set) {
        return set.set != null && "deep".equals(Obj.str(set.set, "progress", "shallow"));
    }

    /** The members in the order they're shown and sung: the set's {@code order} (repeats kept), else its members. */
    public List<SubjectRef> ordered(Subject set) {
        List<SubjectRef> present = members(set);
        if (set.set == null || set.set.get("order") == null) return present;
        List<SubjectRef> out = new ArrayList<>();
        for (Object o : Obj.list(set.set, "order")) {
            SubjectRef r = o instanceof String ? SubjectRef.parse((String) o) : null;
            if (r != null && present.contains(r)) out.add(r);
        }
        return out;
    }

    /** Present sets holding a subject as a direct member, listed or worked out ({@code membersFrom}). */
    public List<Subject> holders(SubjectRef member) {
        index();
        return in(heldIn, member);
    }

    /** The sets that hold a subject as a direct member. */
    public List<Subject> parents(SubjectRef member) {
        index();
        return in(listedIn, member);
    }

    @Override
    public CollectionView collection(String player, String setText) {
        Object r = resolve(setText);
        if (!(r instanceof Subject) || ((Subject) r).set == null) return null;
        Subject set = (Subject) r;
        PlayerKnowledge k = store.player(player);
        Entry se = k.entry(set.ref);
        boolean revealed = se != null && se.belief("revealed") != null && truthy(se.belief("revealed").value());
        boolean totalRevealed = se != null && se.belief("totalRevealed") != null && truthy(se.belief("totalRevealed").value());
        // Revealing a set's members as ??? rows shows its size too.
        totalRevealed |= revealed && flag(set.set, "revealMembersAsUnknown");
        List<String> known = new ArrayList<>();
        int collected = 0;
        int size;
        if (deep(set)) {
            Map<SubjectRef, Subject> leaves = leaves(set);
            size = leaves.size();
            for (Map.Entry<SubjectRef, Subject> l : leaves.entrySet()) {
                Entry e = k.entry(l.getKey());
                if (e == null || e.identity != Identity.KNOWN) continue;
                known.add(l.getKey().text());
                if (isCollected(player, l.getValue(), l.getKey())) collected++;
            }
        } else {
            List<SubjectRef> members = members(set);
            size = members.size();
            for (SubjectRef m : members) {
                Entry e = k.entry(m);
                boolean has = isCollected(player, set, m);
                if ((e == null || e.identity != Identity.KNOWN) && !has) continue;
                known.add(m.text());
                if (has) collected++;
            }
        }
        int total = totalRevealed ? size : -1;
        return new CollectionView(revealed, totalRevealed, total, collected, Collections.unmodifiableList(known), totalRevealed ? size - known.size() : -1);
    }

    /** A collection with reveal rules, as their JSON text, and what can move them: null when anything might (the time, the weather). */
    private static final class Reveal {
        final Subject set;
        final String when;
        final String whenTotal;
        final Set<SubjectRef> movedBy;

        Reveal(Subject set, String when, String whenTotal, Set<SubjectRef> movedBy) {
            this.set = set;
            this.when = when;
            this.whenTotal = whenTotal;
            this.movedBy = movedBy;
        }

        boolean movedBy(Set<SubjectRef> touched) {
            if (movedBy == null) return true;
            for (SubjectRef r : touched) {
                if (movedBy.contains(r)) return true;
            }
            return false;
        }
    }

    private List<Reveal> reveals;

    private List<Reveal> reveals() {
        List<Subject> now = freshSets();
        if (reveals == null) {
            List<Reveal> l = new ArrayList<>();
            for (Subject s : now) {
                Object when = s.set.get("reveal");
                Object total = s.set.get("revealTotal");
                if (when == null && total == null) continue;
                Set<SubjectRef> by = new TreeSet<>();
                by.add(s.ref);
                if (!movers(when, by) || !movers(total, by)) by = null;
                l.add(new Reveal(s, when == null ? null : Json.write(when), total == null ? null : Json.write(total), by));
            }
            reveals = l;
        }
        return reveals;
    }

    /**
     * Adds what a condition's answer can depend on: for our own types the subjects it names, with everything in a set.
     * False when that can't be said (another mod's or CommandDeck's types, or one that looks back in time).
     */
    private boolean movers(Object condition, Set<SubjectRef> out) {
        if (condition == null) return true;
        Map<String, Object> c = Obj.map(condition);
        String type = c == null ? "" : Obj.str(c, "type", "");
        if (type.equals("any") || type.equals("all")) {
            for (Object o : Obj.list(c, "of")) {
                if (!movers(o, out)) return false;
            }
            return true;
        }
        if (type.equals("not")) return movers(c.get("of"), out);
        if (!type.startsWith("knowitall.") || type.equals("knowitall.did")) return false;
        for (String key : new String[] {"subject", "set", "member", "book", "item"}) {
            String text = Obj.str(c, key);
            if (text == null) continue;
            SubjectRef r = SubjectRef.parse(text);
            if (r == null && key.equals("item")) r = SubjectRef.parse("item:" + text);
            if (r == null) return false;
            if (key.equals("item")) out.addAll(itemRefs(r));
            addDeep(r, out, 0);
        }
        return true;
    }

    /** A subject, and everything in it if it's a set. */
    void addDeep(SubjectRef r, Set<SubjectRef> out, int depth) {
        out.add(r);
        Subject s = r.kind() == Kind.SET ? store.subject(r) : null;
        if (s == null || s.set == null || depth > MAX_DEPTH) return;
        for (SubjectRef m : members(s)) {
            if (m.kind() == Kind.SET) addDeep(m, out, depth + 1);
            else out.add(m);
        }
    }

    /** What changed in each player's knowledge since their collections were last checked. */
    private final Map<String, Set<SubjectRef>> touched = new TreeMap<>();
    /** When each player's reveal rules were last all asked, by {@link #setsEpoch}. */
    private final Map<String, Long> askedAll = new TreeMap<>();
    /** Per player, the collections whose rules had no answer when asked (off the world's thread, say): asked again next time. */
    private final Map<String, Set<SubjectRef>> unanswered = new TreeMap<>();
    /** Above 0 while one thing a player did is being written down: their collections are checked once, at its end. */
    private int writing;

    private static Set<SubjectRef> of(Map<String, Set<SubjectRef>> m, String player) {
        Set<SubjectRef> s = m.get(player);
        if (s == null) {
            s = new TreeSet<>();
            m.put(player, s);
        }
        return s;
    }

    /** A player's entry or counter of a subject changed: call after every save of one. Checks the collections it can reveal. */
    public void touched(String player, SubjectRef ref) {
        of(touched, player).add(ref);
        checkReveals(player);
    }

    /** Writes down one thing a player did, then checks their collections once. */
    void asOne(String player, Runnable writes) {
        writing++;
        try {
            writes.run();
        } finally {
            writing--;
        }
        checkReveals(player);
    }

    /**
     * Asks the reveal rules that what changed can have moved, and again for what those reveal, until nothing more does.
     * A condition goes through CommandDeck and costs some 40 microseconds, and one drop can write ten facts: asking
     * every rule after every write took 3 to 8 ms.
     */
    private void checkReveals(String player) {
        if (revealing || writing > 0) return;
        revealing = true;
        try {
            for (Set<SubjectRef> what = touched.remove(player); what != null; what = touched.remove(player)) {
                List<Reveal> rules = reveals();
                Long asked = askedAll.put(player, setsEpoch);
                boolean all = asked == null || asked != setsEpoch;
                Set<SubjectRef> again = of(unanswered, player);
                for (Reveal r : rules) {
                    if (!again.remove(r.set.ref) && !all && !r.movedBy(what)) continue;
                    if (!checkReveal(player, r)) again.add(r.set.ref);
                }
            }
        } finally {
            revealing = false;
        }
    }

    /** Reveals the collection if it's time. False when a rule had no answer. */
    private boolean checkReveal(String player, Reveal r) {
        boolean answered = true;
        Subject s = r.set;
        Entry se = store.player(player).entry(s.ref);
        boolean revealed = se != null && se.belief("revealed") != null && truthy(se.belief("revealed").value());
        boolean total = se != null && se.belief("totalRevealed") != null && truthy(se.belief("totalRevealed").value());
        boolean easy = easyMode && s.display == Display.JOURNAL;
        if (!revealed && (r.when != null || easy)) {
            String a = easy ? "TRUE" : ports.evaluate(player, r.when);
            answered = "TRUE".equals(a) || "FALSE".equals(a);
            if ("TRUE".equals(a)) {
                learnAs(player, s.ref, "revealed", true, world());
                revealed = true;
                fireRevealed(player, s.ref, false);
                if (flag(s.set, "revealMembersAsUnknown")) revealDown(player, s, 0);
            }
        }
        if (revealed && !total && (r.whenTotal != null || easy)) {
            String a = easy ? "TRUE" : ports.evaluate(player, r.whenTotal);
            answered &= "TRUE".equals(a) || "FALSE".equals(a);
            if ("TRUE".equals(a)) {
                learnAs(player, s.ref, "totalRevealed", true, world());
                fireRevealed(player, s.ref, true);
            }
        }
        return answered;
    }

    /**
     * A revealed set with {@code revealMembersAsUnknown}: every member the player doesn't know becomes a ??? row; a
     * member set that says the same is revealed in turn and opened the same way (LORE-AND-SONGS.md §4). Only present
     * members: a dormant one never becomes a ???.
     */
    private void revealDown(String player, Subject set, int depth) {
        if (depth > MAX_DEPTH) return;
        for (SubjectRef m : members(set)) {
            Subject ms = store.subject(m);
            if (ms == null) continue;
            if (ms.set != null && flag(ms.set, "revealMembersAsUnknown")) {
                Entry se = store.player(player).entry(m);
                if (se == null || se.belief("revealed") == null || !truthy(se.belief("revealed").value())) {
                    learnAs(player, m, "revealed", true, world());
                    fireRevealed(player, m, false);
                }
                revealDown(player, ms, depth + 1);
            } else if (unknownMembers && store.player(player).entry(m) == null) {
                markUnknown(player, m);
            }
        }
    }

    /** The region a player is in now, as the game has it; null when it can't tell. */
    SubjectRef regionOf(String player) {
        return ports.region(player);
    }

    /**
     * What a place lies in: the building its position is in, for another mod's landmark (the two are then one row); else,
     * for one a player found for themselves, the region they found it in, unless something says otherwise.
     */
    private void settle(String player, Subject place, Object where, Source s) {
        if (place == null || place.ref.kind() != Kind.PLACE) return;
        Map<String, Object> at = Obj.map(where);
        SubjectRef in = null;
        if (!Places.ours(place.ref) && at != null && (place.parent == null || !Places.ours(place.parent))) in = ports.building(at);
        if (in == null && place.parent == null && s.type == SourceType.EXPERIENCE) in = ports.region(player);
        if (in == null || in.equals(place.ref) || in.equals(place.parent) || store.subject(in) == null) return;
        place.parent = in;
        store.saveSubject(place);
    }

    /** A subject's true facts, told by the adapter for a mod below us, which can't call (Proscenium's places). Null: it's gone. */
    public Result provided(String owner, SubjectRef ref, Map<String, Object> facts) {
        return applyProvided(owner, ref.text(), facts);
    }

    /** A place a player has only been told of is a ???: they know what it is, and haven't seen it. */
    private static void toldOf(Entry e, Subject s, Source from) {
        if (!Places.ours(e.subject) || from.type == SourceType.EXPERIENCE || from.type == SourceType.OPERATOR) return;
        e.identity = Identity.UNIDENTIFIED;
        e.hint = Places.hint(s);
        e.hintSource = from;
    }

    /** A ??? row with no hint (a member shown by its set's shape): only its place in the set says what it is. */
    public void markUnknown(String player, SubjectRef ref) {
        Subject sub = store.subject(ref);
        if (sub == null || store.player(player).entry(ref) != null) return;
        Source s = world();
        Entry e = new Entry(player, ref, sub.display, s.at);
        e.identity = Identity.UNIDENTIFIED;
        e.hintSource = s;
        store.saveEntry(e);
        for (Map.Entry<String, List<Listener>> l : listeners.entrySet()) {
            for (Listener x : l.getValue()) {
                try {
                    x.unknownCreated(player, ref.text(), null);
                } catch (RuntimeException ex) {
                    ports.log("listener " + l.getKey() + " failed: " + ex);
                }
            }
        }
        touched(player, ref);
    }

    private Source world() {
        return new Source(SourceType.WORLD, SELF, "trusted", ports.now());
    }

    // ------------------------------------------------------------------ writes

    /**
     * Adds a belief, for any source type (the adapter's observations and imports, operators). Makes the entry if
     * absent, with the subject's display. Returns the change: learned, strengthened or updated.
     */
    public String learnAs(String player, SubjectRef ref, String fact, Object value, Source s) {
        if (fact.equals(NameHistory.FACT)) return nameHistory.learned(player, ref, value, s, false);
        return learnPlain(player, ref, fact, value, s);
    }

    /** {@link #learnAs} for any fact as it is: a name's bookkeeping is {@link NameHistory}'s. */
    String learnPlain(String player, SubjectRef ref, String fact, Object value, Source s) {
        value = Places.told(this, ref, fact, value); // a place's state and holder, in the words a visit uses
        Subject subject = store.subject(ref);
        PlayerKnowledge k = store.player(player);
        Entry e = k.entry(ref);
        if (e == null) {
            e = new Entry(player, ref, subject == null ? Display.JOURNAL : subject.display, s.at);
            toldOf(e, subject, s);
        }
        Belief b = e.beliefFor(fact);
        Object before = b.said().isEmpty() ? null : b.value();
        boolean had = !b.said().isEmpty();
        b.add(s, value);
        if (fact.equals("located")) settle(player, subject, value, s);
        // Knowing a line or a tune is knowing what it is: a book that teaches one the player has as ??? fills it in.
        boolean identified = findsOut(e, fact, value, s);
        if (identified) e.identity = Identity.KNOWN;
        store.saveEntry(e);
        String change = !had ? "learned" : same(before, b.value()) ? "strengthened" : "updated";
        if (identified) fire(player, ref, "exists", "identified", e.display);
        fire(player, ref, fact, change, e.display);
        touched(player, ref);
        toItsPeople(player, ref, fact, value, s);
        sawNames(player, ref, fact, value, s);
        return change;
    }

    /** Seeing something for oneself is learning what it's called now (CONTRACT.md §12.7). */
    private void sawNames(String player, SubjectRef ref, String fact, Object value, Source s) {
        if (s.type != SourceType.EXPERIENCE || !Boolean.TRUE.equals(value) || (!fact.equals("encountered") && !fact.equals("visited"))) return;
        Subject sub = store.subject(ref);
        if (sub == null || sub.nameHistory().isEmpty()) return;
        Entry e = store.player(player).entry(ref);
        if (e != null && e.identity == Identity.KNOWN) nameHistory.seen(player, ref, s, false);
    }

    /**
     * Whether this tells the player what a ??? of theirs is. Meeting it does: picking it up, fighting it, seeing it, going
     * there, reading it. A line or a tune has to be known, from anyone.
     */
    private static boolean findsOut(Entry e, String fact, Object value, Source s) {
        if (e.identity != Identity.UNIDENTIFIED || !Boolean.TRUE.equals(value)) return false;
        if (e.subject.kind() == Kind.LORE || e.subject.kind() == Kind.TUNE) return fact.equals("known");
        return s.type == SourceType.EXPERIENCE && (fact.equals("encountered") || fact.equals("visited") || fact.equals("learned"));
    }

    /**
     * Knowing of a Trork is knowing of the Trorks (CONTRACT.md §12.3a: know it from the name): however a
     * player comes to know a creature by name, met or told (a book, a rumour, a teacher, the world's record), they know
     * of its people from then on, and that it's one of them. What they find out themselves, that it exists, attacks or
     * leaves something behind, they know of the people first-hand; told of it, they know the people exists, from the
     * same source.
     */
    private void toItsPeople(String player, SubjectRef ref, String fact, Object value, Source s) {
        if (ref.kind() != Kind.CREATURE || fact.equals(MEMBER_OF) || fact.startsWith(NameHistory.FACT)) return;
        boolean seen = s.type == SourceType.EXPERIENCE;
        if (seen && (!Boolean.TRUE.equals(value) || (!fact.equals("encountered") && !fact.equals("hostile") && !fact.equals("lootable")))) return;
        String what = seen ? fact : "exists";
        Subject c = store.subject(ref);
        Object of = c == null || c.display != Display.JOURNAL ? null : c.fact(MEMBER_OF);
        SubjectRef people = of instanceof String ? SubjectRef.parse((String) of) : null;
        if (people == null || people.kind() != Kind.PEOPLE || !present(people)) return;
        Entry e = store.player(player).entry(ref);
        if (e == null || e.identity != Identity.KNOWN) return;
        if (e.belief(MEMBER_OF) == null) importFact(player, ref, MEMBER_OF, of, s);
        Entry p = store.player(player).entry(people);
        Belief b = p == null ? null : p.belief(what);
        if (b == null || !truthy(b.value())) importFact(player, people, what, true, s);
    }

    /**
     * Like {@link #learnAs}, but safe to repeat (storage decision 3: imports are one-way and repeatable): the same
     * origin saying the same value again changes nothing, and saying a new value replaces its newest one (a
     * reputation that moved, a damage range that widened). Returns the change, or null when nothing changed.
     */
    public String importFact(String player, SubjectRef ref, String fact, Object value, Source s) {
        if (fact.equals(NameHistory.FACT)) return nameHistory.learned(player, ref, value, s, true);
        return importPlain(player, ref, fact, value, s);
    }

    /** {@link #importFact} for any fact as it is. */
    String importPlain(String player, SubjectRef ref, String fact, Object value, Source s) {
        value = Places.told(this, ref, fact, value);
        Subject subject = store.subject(ref);
        PlayerKnowledge k = store.player(player);
        Entry e = k.entry(ref);
        if (e == null) e = new Entry(player, ref, subject == null ? Display.JOURNAL : subject.display, s.at);
        Belief b = e.beliefFor(fact);
        boolean had = !b.said().isEmpty();
        Object before = had ? b.value() : null;
        if (fact.equals("located")) settle(player, subject, value, s);
        boolean identified = findsOut(e, fact, value, s);
        if (identified) e.identity = Identity.KNOWN;
        if (!b.upsert(s, value)) {
            if (identified) {
                store.saveEntry(e); // met while it was a ???, under a build that left it one
                fire(player, ref, "exists", "identified", e.display);
                touched(player, ref);
            }
            toItsPeople(player, ref, fact, value, s); // known before we knew of peoples
            sawNames(player, ref, fact, value, s); // seen again since it was renamed
            return null;
        }
        store.saveEntry(e);
        if (identified) fire(player, ref, "exists", "identified", e.display);
        String change = !had ? "learned" : same(before, b.value()) ? "strengthened" : "updated";
        fire(player, ref, fact, change, e.display);
        touched(player, ref);
        toItsPeople(player, ref, fact, value, s);
        sawNames(player, ref, fact, value, s);
        return change;
    }

    /**
     * A subject the adapter found while the game runs that the catalogue doesn't list (a discovery region, a
     * reputation group): made present, with source {@code adapter}, if the store hasn't got it. Returns it.
     */
    public Subject adapterSubject(SubjectRef ref, String origin, String names, Map<String, Object> facts) {
        Subject s = store.subject(ref);
        if (s != null) return s;
        s = new Subject(ref, origin, SubjectStatus.PRESENT, new State(ports.now(), Change.APPEARED, facts == null ? Obj.object() : facts, "adapter"));
        s.names = names;
        boolean kept = store.version() == setsAt && !joinsASet(ref);
        store.saveSubject(s);
        if (kept) setsAt = store.version(); // a new region is in no set: nothing needs working out again
        return s;
    }

    /** Whether a subject that wasn't there before would be in some set. */
    private boolean joinsASet(SubjectRef ref) {
        if (listedIn == null || listedIn.containsKey(ref) || ref.kind() == Kind.ITEM || ref.kind() == Kind.SET) return true;
        for (Subject set : sets) {
            Map<String, Object> from = Obj.map(set.set, "membersFrom");
            if (from != null && ref.kind() == Kind.of(Obj.str(from, "kind", "")) && glob(Obj.str(from, "match", ""), ref.id())) return true;
        }
        return false;
    }

    /**
     * One observation of a numeric fact (MODEL.md §4: {@code damage} per hit taken, {@code health} per kill): the
     * player's first-hand range {@code {min, max, n}} widens to include it. Values are kept to 3 decimals.
     */
    public void observeRange(String player, SubjectRef ref, String fact, double v) {
        if (store.subject(ref) == null || Double.isNaN(v) || Double.isInfinite(v) || v < 0) return;
        double x = Math.round(v * 1000) / 1000.0;
        Source exp = new Source(SourceType.EXPERIENCE, null, "trusted", ports.now());
        Entry e = store.player(player).entry(ref);
        Belief b = e == null ? null : e.belief(fact);
        Map<String, Object> range = Obj.object();
        Object mine = null;
        if (b != null) {
            for (Belief.Said s : b.said()) {
                if (s.source.sameOrigin(exp)) {
                    mine = s.value;
                    break;
                }
            }
        }
        if (mine instanceof Map) {
            Map<String, Object> m = Obj.map(mine);
            double lo = m.get("min") instanceof Number ? ((Number) m.get("min")).doubleValue() : x;
            double hi = m.get("max") instanceof Number ? ((Number) m.get("max")).doubleValue() : x;
            long n = m.get("n") instanceof Number ? ((Number) m.get("n")).longValue() : 0;
            range.put("min", Math.min(lo, x));
            range.put("max", Math.max(hi, x));
            range.put("n", n + 1);
        } else {
            range.put("min", x);
            range.put("max", x);
            range.put("n", 1L);
        }
        importFact(player, ref, fact, range, exp);
    }

    // ------------------------------------------------------------------ operators (CONTRACT.md §3.3)

    /** {@code /fieldnotes op grant|correct}: a belief from source {@code operator}, which outranks every other. */
    public void operatorLearn(String player, SubjectRef ref, String fact, Object value, String operatorId) {
        learnAs(player, ref, fact, value, new Source(SourceType.OPERATOR, operatorId, "trusted", ports.now()));
    }

    /** {@code /fieldnotes op revoke}: the player forgets one fact. Returns whether they knew it. */
    public boolean revoke(String player, SubjectRef ref, String fact) {
        Entry e = store.player(player).entry(ref);
        if (e == null || !e.removeBelief(fact)) return false;
        store.saveEntry(e);
        fire(player, ref, fact, "updated", e.display);
        of(touched, player).add(ref); // looked at with the next write, so what was just taken away isn't given back at once
        return true;
    }

    /** {@code /fieldnotes op forget}: one subject, and for a set everything in it, as if it had never happened ({@link Forgetting}). */
    public Forgotten forget(String player, SubjectRef ref, String operatorId) {
        return Forgetting.subject(this, player, ref, operatorId);
    }

    /** The same for every subject of a kind. */
    public Forgotten forget(String player, Kind kind, String operatorId) {
        return Forgetting.kind(this, player, kind, operatorId);
    }

    /** The same for all of it. */
    public Forgotten forgetAll(String player, String operatorId) {
        return Forgetting.all(this, player, operatorId);
    }

    /** Whether a set is complete with these entries left out, which are about to go. */
    boolean isCompleteWithout(String player, Subject set, Set<SubjectRef> going) {
        if (set == null || !isComplete(player, set)) return false;
        Set<SubjectRef> in = new TreeSet<>();
        addDeep(set.ref, in, 0);
        for (SubjectRef r : in) {
            if (going.contains(r)) return false;
        }
        return true;
    }

    /** What a player was just made to forget goes from what they just did, too. */
    void forgot(String player, Predicate<SubjectRef> gone, Set<SubjectRef> entries) {
        List<Deed> l = deeds.get(player);
        if (l != null) l.removeIf(d -> gone.test(d.ref));
        of(touched, player).addAll(entries); // asked about with the next write, as after a revoke: not given back at once
    }

    void tellForgotten(String player, SubjectRef ref, Display display) {
        fire(player, ref, null, "updated", display);
    }

    /** {@code /fieldnotes op truth}: a true value, recorded as a new State with source {@code operator}. */
    public Result setTruth(SubjectRef ref, String fact, Object value) {
        Subject s = store.subject(ref);
        if (s == null) return refused("unknown_subject", ref.text());
        Map<String, Object> facts = new TreeMap<>(s.current().facts);
        if (same(facts.get(fact), value)) return Result.OK;
        facts.put(fact, value);
        s.add(new State(ports.now(), Change.CHANGED, facts, "operator"));
        store.saveSubject(s);
        return Result.OK;
    }

    @Override
    public Result learn(String player, String subject, String fact, Object value, hledjolf.knowitall.api.Source source) {
        Object r = resolve(subject);
        if (r instanceof Result) return (Result) r;
        if (player == null || player.isEmpty() || fact == null || fact.isEmpty()) return refused("invalid", "player and fact are needed");
        Object v = value(value);
        if (v == null) return refused("invalid", "value isn't JSON-level: " + value);
        if (fact.equals(NameHistory.FACT) && !NameHistory.valid(v)) return refused("invalid", "a name is an entry's id, or {\"custom\": text}");
        Source s = source(source, ports.now(), false);
        if (s == null) return refused("invalid", "bad source");
        learnAs(player, ((Subject) r).ref, fact, v, s);
        return Result.OK;
    }

    @Override
    public Result learn(String player, String subject, Map<String, Object> facts, hledjolf.knowitall.api.Source source,
        Map<String, Object> options) {
        Object r = resolve(subject);
        if (r instanceof Result) return (Result) r;
        if (player == null || player.isEmpty() || facts == null || facts.isEmpty()) return refused("invalid", "player and facts are needed");
        Source s = source(source, ports.now(), false);
        if (s == null) return refused("invalid", "bad source");
        Subject place = (Subject) r;
        Map<String, Object> o = options == null ? Map.of() : options;
        Object mark = o.get("mark");
        Object rough = o.get("rough");
        if (mark != null && !(mark instanceof Boolean)) return refused("invalid", "mark is true or false");
        if (rough != null && !(rough instanceof Number && ((Number) rough).doubleValue() > 0 && Double.isFinite(((Number) rough).doubleValue())))
            return refused("invalid", "rough is a radius in blocks, above 0");
        Object name = facts.get(NameHistory.FACT);
        if (name != null && !(name instanceof String)) return refused("invalid", "a told name is text");
        boolean marked = Boolean.TRUE.equals(mark);
        boolean telling = name != null || marked || rough != null;
        if (telling && place.ref.kind() != Kind.PLACE) return refused("invalid", "only a place is told of by name, marked or rough");
        Map<String, Object> at = null;
        if (facts.get("located") != null) {
            at = Obj.map(value(facts.get("located")));
            if (at == null || !(at.get("world") instanceof String) || !(at.get("x") instanceof Number) || !(at.get("z") instanceof Number))
                return refused("invalid", "located is {world, x, y, z}");
            at = new TreeMap<>(at);
        } else if (marked || rough != null) {
            Map<String, Object> truly = Obj.map(place.current().facts.get("located"));
            if (truly != null) at = new TreeMap<>(truly);
        }
        if (rough != null && at != null) at.put("radius", ((Number) rough).doubleValue());
        List<Object[]> rest = new ArrayList<>();
        for (Map.Entry<String, Object> f : new TreeMap<>(facts).entrySet()) {
            if (f.getKey().equals(NameHistory.FACT) || f.getKey().equals("located")) continue;
            Object v = value(f.getValue());
            if (f.getKey().isEmpty() || v == null) return refused("invalid", "a fact needs a JSON-level value: " + f.getKey());
            rest.add(new Object[] {f.getKey(), v});
        }
        if (telling) {
            String why = Places.tell(this, player, place.ref, (String) name, null, source, s, at, marked);
            if (why != null) return refused("invalid", why);
        } else if (at != null) {
            learnAs(player, place.ref, "located", at, s);
        }
        for (Object[] f : rest) learnAs(player, place.ref, (String) f[0], f[1], s);
        return Result.OK;
    }

    @Override
    public Result learnBundle(String player, List<Map<String, Object>> teachings, hledjolf.knowitall.api.Source source) {
        Source s = source(source, ports.now(), false);
        if (s == null) return refused("invalid", "bad source");
        if (teachings == null) return refused("invalid", "no teachings");
        List<Object[]> ok = new ArrayList<>();
        for (Map<String, Object> t : teachings) {
            Object r = resolve(t == null ? null : String.valueOf(t.get("subject")));
            if (r instanceof Result) return (Result) r;
            Object v = value(t.get("value"));
            Object fact = t.get("fact");
            if (!(fact instanceof String) || v == null) return refused("invalid", "teaching needs a fact and a JSON-level value");
            if (fact.equals(NameHistory.FACT) && !NameHistory.valid(v)) return refused("invalid", "a name is an entry's id, or {\"custom\": text}");
            ok.add(new Object[] {((Subject) r).ref, fact, v});
        }
        for (Object[] t : ok) learnAs(player, (SubjectRef) t[0], (String) t[1], t[2], s);
        return Result.OK;
    }

    @Override
    public Result reportYield(String player, String subject, String action, String methodKey, Map<String, Long> items,
        hledjolf.knowitall.api.Source source) {
        Object r = resolve(subject);
        if (r instanceof Result) return (Result) r;
        if (action == null || action.isEmpty() || action.indexOf('|') >= 0 || items == null) return refused("invalid", "action and items are needed");
        Source s = source(source, ports.now(), false);
        if (s == null) return refused("invalid", "bad source");
        SubjectRef from = ((Subject) r).ref;
        if (s.type == SourceType.EXPERIENCE) {
            observeYield(player, from, action, null, items);
        } else {
            for (String item : new TreeMap<>(items).keySet()) {
                SubjectRef ir = SubjectRef.parse("item:" + item);
                if (ir != null) learnAs(player, ir, SOURCE_FACT + from.text() + "|" + action, true, s);
            }
        }
        return Result.OK;
    }

    /** Lore and songs (format 1.1), set by whoever builds the engine; null leaves {@link #hear} unsupported. */
    private knowitall.lore.Songs songs;

    public void songs(knowitall.lore.Songs s) {
        songs = s;
    }

    public knowitall.lore.Songs songs() {
        return songs;
    }

    @Override
    public Result hear(String player, String subject, hledjolf.knowitall.api.Source source) {
        Object r = resolve(subject);
        if (r instanceof Result) return (Result) r;
        SubjectRef ref = ((Subject) r).ref;
        if (ref.kind() != Kind.LORE && ref.kind() != Kind.TUNE) return refused("invalid", "only a lore line or a tune can be heard: " + subject);
        if (player == null || player.isEmpty()) return refused("invalid", "no player");
        Source s = source(source, ports.now(), false);
        if (s == null) return refused("invalid", "bad source");
        if (songs == null) return refused("unsupported", "lore isn't running");
        songs.hear(player, ref, s);
        return Result.OK;
    }

    /** Reciting needs positions and pacing, so the adapter's API does it; the bare engine refuses. */
    @Override
    public hledjolf.knowitall.api.RecitalHandle recite(String speaker, String subject, double radius) {
        return hledjolf.knowitall.api.RecitalHandle.refused(refused("unsupported", "reciting needs a running game"));
    }

    /** Items are the game's, so the adapter's API does it; the bare engine refuses. */
    @Override
    public Result giveBook(String player, String book) {
        return refused("unsupported", "giving a book needs a running game");
    }

    @Override
    public Result createUnknown(String player, String subject, String hintKey, hledjolf.knowitall.api.Source source) {
        Object r = resolve(subject);
        if (r instanceof Result) return (Result) r;
        Source s = source(source, ports.now(), false);
        Subject sub = (Subject) r;
        if (hintKey == null && Places.ours(sub.ref)) hintKey = Places.hint(sub); // what it is, is what they've heard
        if (s == null || hintKey == null) return refused("invalid", "a source and a hint key are needed");
        Entry e = store.player(player).entry(sub.ref);
        if (e != null && e.identity == Identity.KNOWN) return refused("invalid", "already identified");
        if (e == null) e = new Entry(player, sub.ref, sub.display, s.at);
        e.identity = Identity.UNIDENTIFIED;
        e.hint = hintKey;
        e.hintSource = s;
        store.saveEntry(e);
        for (Map.Entry<String, List<Listener>> l : listeners.entrySet()) {
            for (Listener x : l.getValue()) {
                try {
                    x.unknownCreated(player, sub.ref.text(), hintKey);
                } catch (RuntimeException ex) {
                    ports.log("listener " + l.getKey() + " failed: " + ex);
                }
            }
        }
        touched(player, sub.ref);
        return Result.OK;
    }

    @Override
    public Result identify(String player, String subject, hledjolf.knowitall.api.Source source) {
        Object r = resolve(subject);
        if (r instanceof Result) return (Result) r;
        Source s = source(source, ports.now(), false);
        if (s == null) return refused("invalid", "bad source");
        return identifyAs(player, ((Subject) r).ref, s);
    }

    /** Turns a ??? into a known entry (or makes a known one), keeping its history. */
    public Result identifyAs(String player, SubjectRef ref, Source s) {
        Entry e = store.player(player).entry(ref);
        boolean was = e != null && e.identity == Identity.UNIDENTIFIED;
        if (e != null) {
            e.identity = Identity.KNOWN;
            store.saveEntry(e);
        }
        learnAs(player, ref, "exists", true, s);
        if (was) fire(player, ref, "exists", "identified", store.player(player).entry(ref).display);
        return Result.OK;
    }

    @Override
    public Result promote(String player, String subject, String owner) {
        SubjectRef ref = SubjectRef.parse(subject);
        Entry e = ref == null ? null : store.player(player).entry(ref);
        if (e == null) return refused("invalid", "no entry for " + subject);
        if (owner == null || owner.isEmpty()) return refused("invalid", "no owner");
        if (e.display != Display.IMPLICIT) return Result.OK;
        e.display = Display.JOURNAL;
        e.promotedBy = owner;
        store.saveEntry(e);
        fire(player, ref, null, "promoted", e.display);
        return Result.OK;
    }

    @Override
    public Result tag(String player, String subject, String tag, String owner) {
        SubjectRef ref = SubjectRef.parse(subject);
        Entry e = ref == null ? null : store.player(player).entry(ref);
        if (e == null) return refused("invalid", "no entry for " + subject);
        if (tag == null || tag.isEmpty() || owner == null || owner.isEmpty()) return refused("invalid", "tag and owner are needed");
        if (e.tag(tag, owner)) store.saveEntry(e);
        return Result.OK;
    }

    @Override
    public Result untag(String player, String subject, String tag, String owner) {
        SubjectRef ref = SubjectRef.parse(subject);
        Entry e = ref == null ? null : store.player(player).entry(ref);
        if (e == null) return refused("invalid", "no entry for " + subject);
        if (!e.untag(tag, owner)) {
            for (Entry.Tag t : e.tags()) {
                if (t.tag.equals(tag)) return refused("not_owner", "only " + t.owner + " can remove " + tag);
            }
            return Result.OK;
        }
        store.saveEntry(e);
        return Result.OK;
    }

    // ------------------------------------------------------------------ observations (the adapter's)

    /** One trial with no loot rule or bonus in force: a chest's contents, a reported yield, a drop the rules don't reach. */
    public void observeYield(String player, SubjectRef subject, String action, String place, Map<String, Long> items) {
        asOne(player, () -> {
            count(player, subject, action, place, null, items, "", null);
            learnYield(player, subject, action, items);
        });
    }

    /**
     * One final drop a player caused (CONTRACT.md §3.4a: one {@code core.loot_dropped}, or a roll that gave nothing).
     *
     * @param rolled the list that rolled, or null when none did
     * @param swapped whether a rule swapped that list in
     * @param fingerprint the rules and bonuses in force; {@code ""} for none
     * @param odds the player's odds under that fingerprint, or null when they couldn't be had (the trial then weighs 1)
     */
    public void observeDrop(String player, SubjectRef subject, String action, String rolled, boolean swapped, Map<String, Long> items,
                            String fingerprint, RuledOdds odds) {
        Route r = route(subject, action);
        // A tool's own route rolls its own list, which the event can't name.
        boolean other = rolled != null && !action.startsWith("break:") && (swapped || r == null || !rolled.equals(r.listId));
        asOne(player, () -> {
            count(player, subject, action, null, other ? rolled : null, items, fingerprint == null ? "" : fingerprint, odds);
            learnYield(player, subject, action, items);
        });
    }

    /**
     * Whether one roll can give nothing: a break or kill that dropped nothing is then a trial. False when something
     * always drops (so something else stopped it: creative mode, the wrong tool) or the odds aren't known.
     */
    public boolean canGiveNothing(SubjectRef subject, String action, String list) {
        Route r = list == null ? route(subject, action) : null;
        if (list == null && (r == null || r.item != null)) return false;
        Map<String, ItemOdds> base = catalogue == null ? null : catalogue.listOdds(list != null ? list : r.listId);
        if (base == null || base.isEmpty()) return false;
        for (ItemOdds o : base.values()) {
            if (o.chance >= 1 - 1e-9) return false;
        }
        return true;
    }

    private void count(String player, SubjectRef subject, String action, String place, String list, Map<String, Long> items, String fingerprint,
                       RuledOdds odds) {
        count(player, subject, action, place, list, items, fingerprint, odds, null);
    }

    private void count(String player, SubjectRef subject, String action, String place, String list, Map<String, Long> items, String fingerprint,
                       RuledOdds odds, String foundIn) {
        String gv = catalogue == null ? null : catalogue.gameVersion;
        Counter c = store.player(player).counter(Counter.key(subject, action, place, list));
        if (c == null) c = new Counter(subject, action, place, list, gv);
        c = c.under(catalogue == null ? null : catalogue.signature(subject, action, list), gv);
        if (foundIn != null) c.foundIn(foundIn, 1);
        deed(player, subject, action);
        if (fingerprint.isEmpty()) c.trial(items);
        else c.trial(items, fingerprint, weights(subject, action, list, odds), baseItems(subject, action, list));
        store.saveCounter(player, c);
        touched(player, subject);
    }

    /** What a yield teaches first-hand: that the subject exists and gives things, and that each item came from it. */
    public void learnYield(String player, SubjectRef subject, String action, Map<String, Long> items) {
        asOne(player, () -> writeYield(player, subject, action, items));
    }

    private void writeYield(String player, SubjectRef subject, String action, Map<String, Long> items) {
        Source exp = new Source(SourceType.EXPERIENCE, null, "trusted", ports.now());
        boolean any = false;
        for (Long q : items.values()) any |= q != null && q > 0;
        if (store.subject(subject) != null) {
            importFact(player, subject, "encountered", true, exp);
            // MODEL.md §4: lootable, by experience, once something dropped from one.
            if (any && (subject.kind() == Kind.CREATURE || subject.kind() == Kind.BLOCK)) importFact(player, subject, "lootable", true, exp);
            if (any && action.equals("harvest") && subject.kind() == Kind.BLOCK) importFact(player, subject, "harvestable", true, exp);
        }
        for (Map.Entry<String, Long> i : new TreeMap<>(items).entrySet()) {
            if (i.getValue() <= 0) continue;
            SubjectRef ir = SubjectRef.parse("item:" + i.getKey());
            if (ir == null || store.subject(ir) == null) continue;
            importFact(player, ir, "encountered", true, exp);
            importFact(player, ir, SOURCE_FACT + subject.text() + "|" + action, true, exp);
        }
    }

    /**
     * A player opened a container the game filled (MODEL.md §3.4: one trial per chest, by position, across all players).
     * The first opener anywhere counts the trial; every opener learns what's inside. Counted per block spawner's tier
     * and drop list when the filling was seen ({@code Store.saveRolled}), with the zone it was found in (decision 12).
     *
     * @param foundIn the place the chest is in, or null
     */
    public void observeOpened(String player, String containerKey, SubjectRef container, SubjectRef foundIn, Map<String, Long> contents) {
        String[] by = store.rolled(containerKey);
        if (store.markOpened(containerKey)) {
            asOne(player, () -> {
                count(player, container, "open", by == null || by[0].isEmpty() ? null : by[0], by == null ? null : by[1], contents, "", null,
                    foundIn == null ? null : foundIn.text());
                learnYield(player, container, "open", contents);
            });
            return;
        }
        deed(player, container, "open");
        seenInside(player, container, contents);
    }

    /** What looking into a container teaches when it says nothing of any drop list: one a player filled, or one already counted. */
    public void seenInside(String player, SubjectRef container, Map<String, Long> contents) {
        Source exp = new Source(SourceType.EXPERIENCE, null, "trusted", ports.now());
        asOne(player, () -> {
            if (store.subject(container) != null) importFact(player, container, "encountered", true, exp);
            for (Map.Entry<String, Long> i : new TreeMap<>(contents).entrySet()) {
                SubjectRef ir = SubjectRef.parse("item:" + i.getKey());
                if (ir != null && store.subject(ir) != null && i.getValue() > 0) importFact(player, ir, "encountered", true, exp);
            }
        });
    }

    // ------------------------------------------------------------------ names (since 1.3)

    /** Subjects' names, and what players know of them. */
    public NameHistory nameHistory() {
        return nameHistory;
    }

    @Override
    public List<Map<String, Object>> names(String subject) {
        Object r = resolve(subject);
        return r instanceof Subject ? nameHistory.names(((Subject) r).ref) : new ArrayList<Map<String, Object>>();
    }

    /**
     * The name a player knows a subject by: their own, else the newest they know of its names; a keyed name as its key
     * (the adapter answers in words). Null when they don't know it, know it only as a ???, or know none of its names.
     */
    @Override
    public String knownName(String player, String subject) {
        Object r = resolve(subject);
        if (!(r instanceof Subject) || player == null) return null;
        SubjectRef ref = ((Subject) r).ref;
        Entry e = store.player(player).entry(ref);
        if (e == null || e.identity != Identity.KNOWN) return null;
        String own = nameHistory.custom(player, ref);
        if (own != null) return own;
        NameEntry best = nameHistory.best(player, ref);
        return best == null ? null : NameHistory.plain(best.name);
    }

    // ------------------------------------------------------------------ registrations

    @Override
    public Result registerSubjectProvider(String owner, SubjectProvider provider) {
        if (owner == null || owner.isEmpty() || owner.indexOf('/') >= 0 || provider == null) return refused("invalid", "owner and provider are needed");
        providers.put(owner, provider);
        List<String> subs;
        try {
            subs = provider.subjects();
        } catch (RuntimeException e) {
            return refused("invalid", "subjects() failed: " + e);
        }
        int refusedCount = 0;
        for (String text : subs == null ? Collections.<String>emptyList() : subs) {
            Map<String, Object> facts;
            try {
                facts = provider.state(text);
            } catch (RuntimeException e) {
                facts = null;
            }
            if (!applyProvided(owner, text, facts).ok()) refusedCount++;
        }
        if (refusedCount > 0) ports.log(owner + ": " + refusedCount + " provided subjects refused");
        return Result.OK;
    }

    @Override
    public Result providerChanged(String owner, String subject, Map<String, Object> facts) {
        if (!providers.containsKey(owner)) return refused("not_owner", owner + " has no provider");
        return applyProvided(owner, subject, facts);
    }

    private Result applyProvided(String owner, String text, Map<String, Object> facts) {
        SubjectRef ref = SubjectRef.parse(text);
        if (ref == null) return refused("invalid", "not a subject reference: " + text);
        boolean own = owner.equals(ref.owner());
        Map<String, Object> clean = null;
        List<NameEntry> names = null;
        if (facts != null) {
            Object v = value(facts);
            if (!(v instanceof Map)) return refused("invalid", "facts aren't JSON-level");
            clean = new TreeMap<>(Obj.map(v));
            Object given = clean.remove("names");
            if (given != null) {
                try {
                    names = NameHistory.read(given, store.subject(ref), owner, own);
                } catch (IllegalArgumentException e) {
                    return refused("invalid", text + ": " + e.getMessage());
                }
            }
        }
        for (String f : clean == null ? Collections.<String>emptySet() : clean.keySet()) {
            String of = Subject.factOwner(f);
            if (of == null ? !own : !of.equals(owner)) return refused("not_owner", f + " on " + text + " isn't " + owner + "'s to say");
        }
        Time now = ports.now();
        String src = "provider:" + owner;
        Subject s = store.subject(ref);
        if (!own) {
            // Its own facts on somebody else's subject, which has to be there; or names it gives it.
            if (clean != null && ((clean.isEmpty() && names == null) || (s == null && ref.owner() != null))) return refused("not_owner", text + " isn't in " + owner + "'s namespace");
            if (s == null || s.status() != SubjectStatus.PRESENT) return clean == null ? Result.OK : refused("unknown_subject", text);
            boolean changed = s.annotate(owner, clean, now, src);
            if (names != null) changed |= nameHistory.write(s, names);
            if (changed) store.saveSubject(s);
            return Result.OK;
        }
        if (clean != null && s != null) clean = s.keeping(clean, owner);
        if (clean == null) {
            if (s != null && !s.destroyed()) {
                s.add(new State(now, Change.DESTROYED, s.current().facts, src));
                store.saveSubject(s);
            }
            return Result.OK;
        }
        if (s == null) {
            s = new Subject(ref, owner, SubjectStatus.PRESENT, new State(now, Change.APPEARED, clean, src));
            if (names != null) nameHistory.write(s, names);
            store.saveSubject(s);
        } else {
            boolean changed = false;
            if (s.destroyed() || !s.current().facts.equals(new TreeMap<>(clean))) {
                s.add(new State(now, s.destroyed() ? Change.APPEARED : Change.CHANGED, clean, src));
                if (s.status() != SubjectStatus.PRESENT) s.setStatus(SubjectStatus.PRESENT);
                changed = true;
            }
            if (names != null) changed |= nameHistory.write(s, names);
            if (changed) store.saveSubject(s);
        }
        return Result.OK;
    }

    @Override
    public Result registerListener(String owner, Listener listener) {
        if (owner == null || owner.isEmpty() || listener == null) return refused("invalid", "owner and listener are needed");
        List<Listener> l = listeners.get(owner);
        if (l == null) {
            l = new ArrayList<>();
            listeners.put(owner, l);
        }
        l.add(listener);
        return Result.OK;
    }

    @Override
    public int removeAll(String owner) {
        int n = 0;
        if (providers.remove(owner) != null) n++;
        List<Listener> l = listeners.remove(owner);
        if (l != null) n += l.size();
        return n;
    }

    /** Sidecars' declared sources (CONTRACT.md §6). Replaces that owner's earlier ones. */
    public void declareSources(String owner, List<Declared> sources) {
        for (List<Declared> l : declared.values()) {
            for (int i = l.size() - 1; i >= 0; i--) {
                if (l.get(i).owner.equals(owner)) l.remove(i);
            }
        }
        for (Declared d : sources) {
            List<Declared> l = declared.get(d.item.text());
            if (l == null) {
                l = new ArrayList<>();
                declared.put(d.item.text(), l);
            }
            l.add(d);
        }
    }

    // ------------------------------------------------------------------ events

    /** The action of looking something up in Field Notes, for {@link #did}. */
    public static final String LOOKED_UP = "look_up";
    /** The action of walking into a place, known or not. */
    public static final String VISITED = "visit";
    /** The action of putting a place on one's map, from Field Notes. */
    public static final String MARKED = "mark";
    /** The action of giving something a name of one's own (CONTRACT.md §12.7). */
    public static final String NAMED = "name";
    /** What a player can do with a book, as {@code knowitall.did} asks for it: {@code found} on a shelf, {@code taken} off it, read, put back. */
    public static final String FOUND = "found";
    public static final String TAKEN = "taken";
    public static final String READ = "read";
    public static final String SHELVED = "shelved";
    public static final String EATEN = "eaten";

    /** A player ate it: they know it can be eaten, first-hand, whatever they'd been told. */
    public void ate(String player, SubjectRef item) {
        Source exp = new Source(SourceType.EXPERIENCE, null, "trusted", ports.now());
        importFact(player, item, "encountered", true, exp);
        importFact(player, item, "edible", true, exp);
        deed(player, item, EATEN);
    }

    /** Something a player did or found out themselves, remembered for a while (not kept over a restart). */
    private static final class Deed {
        final SubjectRef ref;
        /** The action, or the fact after {@code "fact:"}. */
        final String what;
        final long wall;

        Deed(SubjectRef ref, String what, long wall) {
            this.ref = ref;
            this.what = what;
            this.wall = wall;
        }
    }

    private static final int MAX_DEEDS = 100;
    private final Map<String, List<Deed>> deeds = new TreeMap<>();

    /** Remembers that a player just did something to a subject, or first learned or updated a fact of it. */
    public void deed(String player, SubjectRef ref, String what) {
        List<Deed> l = deeds.get(player);
        if (l == null) {
            l = new ArrayList<>();
            deeds.put(player, l);
        }
        l.add(new Deed(ref, what, ports.now().wall));
        if (l.size() > MAX_DEEDS) l.remove(0);
    }

    /** Forgets that a player did something to a subject, or ({@code what} null) anything: it was undone, or is to be done afresh. */
    public void undo(String player, SubjectRef ref, String what) {
        List<Deed> l = deeds.get(player);
        if (l != null) l.removeIf(d -> d.ref.equals(ref) && (what == null || what.equals(d.what)));
    }

    /**
     * Whether the player did it in the last {@code seconds} (the {@code knowitall.did} condition): by subject, by
     * membership of a set, or by kind; any of them null for any. {@code action} "break" takes breaking with any tool.
     */
    public boolean did(String player, SubjectRef subject, Subject set, Kind kind, String action, String fact, double seconds) {
        List<Deed> l = deeds.get(player);
        if (l == null) return false;
        long since = ports.now().wall - (long) (seconds * 1000);
        for (Deed d : l) {
            if (d.wall < since || (subject != null && !subject.equals(d.ref)) || (kind != null && d.ref.kind() != kind)) continue;
            if (fact != null ? !d.what.equals("fact:" + fact) : action != null && !d.what.equals(action) && !d.what.startsWith(action + ":")) continue;
            if (fact == null && action == null && d.what.startsWith("fact:")) continue;
            if (set == null || holds(set, d.ref)) return true;
        }
        return false;
    }

    private void fire(String player, SubjectRef ref, String fact, String change, Display display) {
        if (fact != null && (change.equals("learned") || change.equals("updated"))) deed(player, ref, "fact:" + fact);
        for (Map.Entry<String, List<Listener>> l : listeners.entrySet()) {
            for (Listener x : l.getValue()) {
                try {
                    x.knowledgeChanged(player, ref.text(), fact, change, display.text());
                } catch (RuntimeException e) {
                    ports.log("listener " + l.getKey() + " failed: " + e);
                }
            }
        }
    }

    private BusEvents bus;

    /** Publishes this world's events on the shared bus too (CONTRACT.md §3.5). */
    public void publish(BusEvents.Sink sink) {
        bus = new BusEvents(this, sink);
        registerListener(SELF, bus);
    }

    /** A player completed a set, and what completing it gives has been given. */
    public void setCompleted(String player, SubjectRef set) {
        if (bus != null) bus.setCompleted(player, set.text());
    }

    /** A current name of {@code subject} refers to one whose current names just changed (CONTRACT.md §12.7). */
    void fireNameReference(SubjectRef subject, String entry, SubjectRef renamed) {
        for (Map.Entry<String, List<Listener>> l : listeners.entrySet()) {
            for (Listener x : l.getValue()) {
                try {
                    x.nameReferenceChanged(subject.text(), entry, renamed.text());
                } catch (RuntimeException e) {
                    ports.log("listener " + l.getKey() + " failed: " + e);
                }
            }
        }
    }

    private void fireRevealed(String player, SubjectRef set, boolean total) {
        for (Map.Entry<String, List<Listener>> l : listeners.entrySet()) {
            for (Listener x : l.getValue()) {
                try {
                    x.collectionRevealed(player, set.text(), total);
                } catch (RuntimeException e) {
                    ports.log("listener " + l.getKey() + " failed: " + e);
                }
            }
        }
    }

    /** Catalogue items, for operator listings. */
    public List<CatalogueItem> catalogueItems() {
        return catalogue == null ? new ArrayList<>() : catalogue.items();
    }
}
