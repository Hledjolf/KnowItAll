package knowitall.sidecar;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import knowitall.engine.Knowledge;
import knowitall.engine.NameHistory;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.json.Json;
import knowitall.json.Obj;
import knowitall.model.Change;
import knowitall.model.Display;
import knowitall.model.NameEntry;
import knowitall.model.State;
import knowitall.model.Subject;
import knowitall.model.SubjectStatus;
import knowitall.model.Time;
import knowitall.store.Store;

/**
 * The {@code knowitall.sidecar} 1.1 format (CONTRACT.md §6, §10 and §11; a 1.0 file stays valid), loaded the way CommandDeck's shared loader will (MOD-FOLDER-
 * STANDARD.md, "Server overrides"): every mod's files at once, ids qualified, then checked, then applied. A file that
 * doesn't read, or names an id that an installed mod doesn't have, is refused, naming the file and the id; it never
 * stops the others. A reference into a mod that isn't installed is skipped with a note and stays dormant.
 */
public final class Sidecars {
    public static final String FORMAT = "knowitall.sidecar";
    public static final String VERSION = "1.4";

    /** The fact keys every subject may carry (MODEL.md §3.2). */
    static final Set<String> CORE_FACTS = new HashSet<>(Arrays.asList("exists", "encountered", "visited", "named", "located", "learned", "standing",
        "hostile", "lootable", "harvestable", "edible", "health", "damage", "text", "known", "heard", Knowledge.MEMBER_OF,
        knowitall.engine.NameHistory.FACT));
    /** How a book looks as an item (CONTRACT.md §11.2). */
    static final Set<String> LOOKS = new HashSet<>(Arrays.asList("book", "scroll", "sheet"));
    static final Set<String> COLLECTED_BY = new HashSet<>(Arrays.asList("pickup", "kill", "visit", "see", "read", "learn", "complete", "know"));
    /** What a set definition keeps (its {@code onComplete} is held apart, in {@link #completions}). */
    static final String[] SET_KEYS = {"members", "membersFrom", "collectedBy", "reveal", "revealTotal", "order", "progress", "revealMembersAsUnknown",
        "kind", "credit", "language", "seconds_per_line", "seconds_between_verses"};

    /** A mod's {@code learning} block (CONTRACT.md §10), with the defaults filled in. */
    public static final class Learning {
        public static final Learning DEFAULT = new Learning(2, 0, true, true, false);
        public final int hearingsToLearn;
        /** Words a line shows after one hearing; 0: none. */
        public final int firstWords;
        public final boolean trustedTextLearnsAtOnce;
        public final boolean tuneByWholeVerse;
        public final boolean tuneByMusic;

        Learning(int hearingsToLearn, int firstWords, boolean trustedTextLearnsAtOnce, boolean tuneByWholeVerse, boolean tuneByMusic) {
            this.hearingsToLearn = hearingsToLearn;
            this.firstWords = firstWords;
            this.trustedTextLearnsAtOnce = trustedTextLearnsAtOnce;
            this.tuneByWholeVerse = tuneByWholeVerse;
            this.tuneByMusic = tuneByMusic;
        }

        /** The same, with what an operator set for every mod (null: this one's own). */
        public Learning with(Integer hearings, Integer words, Boolean trustedAtOnce) {
            if (hearings == null && words == null && trustedAtOnce == null) return this;
            return new Learning(hearings != null ? hearings : hearingsToLearn, words != null ? words : firstWords,
                trustedAtOnce != null ? trustedAtOnce : trustedTextLearnsAtOnce, tuneByWholeVerse, tuneByMusic);
        }

        /** Parses a {@code learning} block; throws {@link Bad} naming what's wrong. */
        static Learning parse(Map<String, Object> b) {
            if (b == null) return DEFAULT;
            Map<String, Object> lore = Obj.map(b, "lore");
            Map<String, Object> tune = Obj.map(b, "tune");
            if (b.get("lore") != null && lore == null) throw new Bad("learning.lore isn't an object");
            if (b.get("tune") != null && tune == null) throw new Bad("learning.tune isn't an object");
            long n = lore == null ? 2 : Obj.lng(lore, "hearingsToLearn", 2);
            if (n < 1 || n > 100) throw new Bad("learning.lore.hearingsToLearn " + n + " isn't 1 to 100");
            int words = 0;
            String partial = lore == null ? "none" : Obj.str(lore, "partialAfterFirstHearing", "none");
            if (!"none".equals(partial)) {
                if (!partial.startsWith("firstWords:")) throw new Bad("learning.lore.partialAfterFirstHearing " + partial + " isn't none or firstWords:<n>");
                try {
                    words = Integer.parseInt(partial.substring("firstWords:".length()));
                } catch (NumberFormatException e) {
                    throw new Bad("learning.lore.partialAfterFirstHearing " + partial + ": not a number");
                }
                if (words < 1 || words > 20) throw new Bad("learning.lore.partialAfterFirstHearing " + partial + " isn't 1 to 20 words");
            }
            boolean trusted = lore == null || Obj.bool(lore, "trustedTextLearnsAtOnce", true);
            boolean verse = true;
            boolean music = false;
            if (tune != null && tune.get("learnBy") != null) {
                List<Object> by = tune.get("learnBy") instanceof String ? java.util.Collections.singletonList(tune.get("learnBy")) : Obj.list(tune, "learnBy");
                verse = false;
                for (Object o : by) {
                    if ("hear-whole-verse".equals(o)) verse = true;
                    else if ("hear-music".equals(o)) music = true;
                    else throw new Bad("learning.tune.learnBy " + o + " isn't hear-whole-verse or hear-music");
                }
            }
            return new Learning((int) n, words, trusted, verse, music);
        }
    }

    /** Each mod's learning rules, by mod id. */
    public final Map<String, Learning> learning = new TreeMap<>();

    /** The learning rules for a lore or tune subject: its own mod's, or the defaults. */
    public Learning learningFor(SubjectRef ref) {
        Learning l = ref == null || ref.owner() == null ? null : learning.get(ref.owner());
        return l == null ? Learning.DEFAULT : l;
    }

    /** One mod's files: path inside its {@code knowitall/} folder → text. */
    public static final class ModFiles {
        public final String mod;
        public final Map<String, String> files;

        public ModFiles(String mod, Map<String, String> files) {
            this.mod = mod;
            this.files = new TreeMap<>(files);
        }
    }

    /** What loading did, for the log and the operator's listing. Lists in mod, then file order. */
    public static final class Report {
        public final List<String> loaded = new ArrayList<>();
        public final List<String> refused = new ArrayList<>();
        public final List<String> dormant = new ArrayList<>();
        public int subjects;
        public int sets;
        public int sources;
        public int books;
    }

    /** A book's contents (CONTRACT.md §6, {@code books}): a fixed bundle. */
    public static final class Book {
        public final SubjectRef ref;
        public final boolean trusted;
        public final List<Map<String, Object>> teaches;
        public final List<Map<String, Object>> creates;
        public final List<Map<String, Object>> odds;
        /** How it looks as an item: {@code book}, {@code scroll} or {@code sheet}. */
        public String look = "book";
        /** Its tags ({@code topic:<id>}): what {@link Sidecars#recover} draws by. */
        public final Set<String> tags = new TreeSet<>();
        /** What it draws at random when it's made or first used (format 1.4); empty for a book that says the same every time. */
        public final List<Pool> pools = new ArrayList<>();
        /** Where a shelf or a stone can have it (format 1.4), or null for anywhere. */
        Where where;
        /** A language key for what's written in it, or null: then what it teaches is. */
        public String text;

        Book(SubjectRef ref, boolean trusted, List<Map<String, Object>> teaches, List<Map<String, Object>> creates, List<Map<String, Object>> odds) {
            this.ref = ref;
            this.trusted = trusted;
            this.teaches = teaches;
            this.creates = creates;
            this.odds = odds;
        }
    }

    /** A reveal step (CONTRACT.md §6, {@code unknowns}): on a fixed trigger, create ???s. */
    public static final class Step {
        /** {@code readBook}, {@code identified} or {@code collected}. */
        public final String when;
        public final SubjectRef on;
        public final List<Map<String, Object>> creates;

        Step(String when, SubjectRef on, List<Map<String, Object>> creates) {
            this.when = when;
            this.on = on;
            this.creates = creates;
        }
    }

    public final Map<String, Book> books = new TreeMap<>();
    /** Sets with an {@code onComplete} (the book-set template), by set reference: what completing them gives. */
    public final Map<String, Book> completions = new TreeMap<>();
    /** What sets say marks completing them ({@code onComplete.recognition}), by set reference. */
    private final Map<String, Recognition> recognitions = new TreeMap<>();
    /** Game items that are a book by themselves ({@code books[].item}), to the book's reference. */
    private final Map<String, SubjectRef> bookItems = new TreeMap<>();
    /** Shows recognition; null shows none. */
    public Recognition.Stage stage;
    /** The operator setting {@code Notices.Recognition}: off shows nothing and runs no commands. */
    public boolean recognition = true;
    /** {@code Notices.RecognitionCommands}: off, a completed set's commands don't run; its banner still shows. */
    public boolean recognitionCommands = true;
    public final List<Step> steps = new ArrayList<>();
    private final Store store;
    private final Knowledge knowledge;
    private final java.util.function.Predicate<String> installed;

    /** Prior weight, in trials, of odds a book tells (provisional, data later). */
    public static final double TOLD_WEIGHT = 10;

    public Sidecars(Store store, Knowledge knowledge, java.util.function.Predicate<String> installed) {
        this.store = store;
        this.knowledge = knowledge;
        this.installed = installed;
        if (knowledge != null) {
            // Reveal steps on their fixed triggers (decision 8): identified, and a first "collected" fact.
            knowledge.registerListener(Knowledge.SELF, new hledjolf.knowitall.api.Listener() {
                @Override
                public void knowledgeChanged(String player, String subject, String fact, String change, String display) {
                    if ("identified".equals(change)) fireSteps("identified", player, subject);
                    if ("encountered".equals(fact) || "visited".equals(fact) || "learned".equals(fact) || "known".equals(fact)) {
                        if ("learned".equals(change)) fireSteps("collected", player, subject);
                        if (!"strengthened".equals(change)) checkComplete(player, subject);
                    } else if ("learned".equals(change) || "identified".equals(change)) {
                        checkComplete(player, subject); // collectedBy know: anything they know of it will do
                    }
                }
            });
        }
    }

    private void fireSteps(String trigger, String player, String subject) {
        for (Step st : new ArrayList<>(steps)) {
            if (!st.when.equals(trigger) || !st.on.text().equals(subject)) continue;
            for (Map<String, Object> c : st.creates) {
                knowledge.createUnknown(player, Obj.str(c, "unknown"), Obj.str(c, "hint"), new hledjolf.knowitall.api.Source("text", st.on.text(), "trusted"));
            }
        }
    }

    /** The fact on a set's entry that marks it completed, so completing it gives and is announced once per player. */
    public static final String COMPLETED = "completed";

    /**
     * A member was collected: every set it completes, at any depth (a line can complete its verse, and so its carol),
     * gives its {@code onComplete} if it has one and is announced, each once per player (CONTRACT.md §3.5, §6).
     */
    void checkComplete(String player, String member) {
        SubjectRef m = SubjectRef.parse(member);
        if (m == null) return;
        List<SubjectRef> todo = new ArrayList<>();
        Set<SubjectRef> done = new TreeSet<>();
        todo.add(m);
        while (!todo.isEmpty()) {
            SubjectRef next = todo.remove(0);
            if (!done.add(next)) continue;
            for (Subject set : knowledge.holders(next)) {
                // A set holding one that isn't complete can't be complete either, so only complete ones lead further up.
                if (!knowledge.isComplete(player, set)) continue;
                todo.add(set.ref);
                knowitall.model.Entry se = store.player(player).entry(set.ref);
                if (se != null && se.belief(COMPLETED) != null && Boolean.TRUE.equals(se.belief(COMPLETED).value())) continue;
                // Marked first: the bundle's own teachings can collect members of other sets, and this one mustn't fire twice.
                knowledge.learnAs(player, set.ref, COMPLETED, true,
                    new knowitall.model.Source(knowitall.model.SourceType.WORLD, Knowledge.SELF, "trusted", knowledge.now()));
                Book b = completions.get(set.ref.text());
                if (b != null) give(player, b, null, hledjolf.knowitall.api.Source.text(set.ref.text(), true));
                recognise(player, set);
                knowledge.setCompleted(player, set.ref);
            }
        }
    }

    /**
     * What marks completing a set (CONTRACT.md §11.1): its own, else the default for a set players see that isn't
     * inside another, else nothing.
     */
    public Recognition recognitionOf(Subject set) {
        Recognition r = recognitions.get(set.ref.text());
        if (r != null) return r;
        return set.display == Display.JOURNAL && knowledge.holders(set.ref).isEmpty() ? Recognition.DEFAULT : Recognition.NONE;
    }

    private void recognise(String player, Subject set) {
        if (stage == null || !recognition) return;
        Recognition r = recognitionOf(set);
        List<String> run = new ArrayList<>();
        for (Recognition.Command c : recognitionCommands ? r.commands : java.util.Collections.<Recognition.Command>emptyList()) {
            if (c.condition == null || knowledge.holds(player, c.condition)) run.add(c.run);
        }
        if (r.banner.equals("none") && r.sound == null && run.isEmpty()) return;
        try {
            stage.recognise(player, set.ref, r, run);
        } catch (RuntimeException e) {
            knowledge.log("recognising " + set.ref + " failed: " + e);
        }
    }

    /** What teaches by being there ({@code teachers}), by {@code <mod>/<id>}. */
    public final Map<String, Teacher> teachers = new TreeMap<>();
    /** Lore lines with tags, by reference: {@code topic:<id>}. */
    private final Map<String, Set<String>> loreTags = new TreeMap<>();
    /** Where tagged lines can be found, for those that say. */
    private final Map<String, Where> loreWhere = new TreeMap<>();
    /** The operator settings {@code Learning.RandomLean} and {@code Learning.UnknownWeight}. */
    public String randomLean = Pool.UNKNOWN;
    public int unknownWeight = 3;

    /** What {@link #recover} taught. */
    public static final class Recovered {
        /** {@code this} (the thing looked at), {@code region}, {@code book} or {@code line}. */
        public final String kind;
        public final SubjectRef ref;
        /** Its name's language key (a line's: its words), or null. */
        public final String names;
        /** What a random book turned out to hold, or null. */
        public final List<SubjectRef> drawn;

        Recovered(String kind, SubjectRef ref, String names) {
            this(kind, ref, names, null);
        }

        Recovered(String kind, SubjectRef ref, String names, List<SubjectRef> drawn) {
            this.kind = kind;
            this.ref = ref;
            this.names = names;
            this.drawn = drawn;
        }
    }

    /**
     * Lore recovered from a thing in the world (CONTRACT.md §7): {@code what_this_is} teaches the thing itself,
     * {@code this_region} the place it's in, and any other topic one book or line tagged {@code topic:<id>} that the
     * player doesn't know, drawn from {@code seed}. With no topic, any tagged one. Null when there's nothing to learn.
     * What's kept to certain places ({@code where}) is found only there, and before anything that can be anywhere: a
     * crypt's shelves give up the crypt's own lore first.
     */
    public Recovered recover(String player, SubjectRef block, SubjectRef place, Where.Spot spot, String topic, long seed) {
        if ("what_this_is".equals(topic) || "this_region".equals(topic)) {
            boolean here = topic.equals("what_this_is");
            SubjectRef ref = here ? block : place;
            Subject s = ref == null ? null : store.subject(ref);
            if (s == null || s.status() != SubjectStatus.PRESENT) return null;
            knowitall.model.Entry e = store.player(player).entry(ref);
            if (e != null && e.identity == knowitall.model.Identity.KNOWN) return null;
            knowledge.identifyAs(player, ref, new knowitall.model.Source(here ? knowitall.model.SourceType.EXPERIENCE : knowitall.model.SourceType.TEXT,
                here ? null : Knowledge.SELF, "trusted", knowledge.now()));
            return new Recovered(here ? "this" : "region", ref, s.names);
        }
        String tag = topic == null ? null : "topic:" + topic;
        List<Object[]> pool = new ArrayList<>();
        List<Object[]> anywhere = new ArrayList<>();
        for (Book b : books.values()) {
            if (b.tags.isEmpty() || (tag != null && !b.tags.contains(tag)) || (b.where != null && !b.where.holds(spot))) continue;
            knowitall.model.Entry e = store.player(player).entry(b.ref);
            boolean read = e != null && e.belief("learned") != null && Boolean.TRUE.equals(e.belief("learned").value());
            if (read && (b.pools.isEmpty() || !anythingNew(player, b))) continue;
            (b.where == null ? anywhere : pool).add(new Object[] {"book", b.ref});
        }
        for (Map.Entry<String, Set<String>> l : loreTags.entrySet()) {
            SubjectRef ref = SubjectRef.parse(l.getKey());
            Subject s = store.subject(ref);
            if (s == null || s.status() != SubjectStatus.PRESENT || (tag != null && !l.getValue().contains(tag))) continue;
            Where where = loreWhere.get(l.getKey());
            if (where != null && !where.holds(spot)) continue;
            knowitall.model.Entry e = store.player(player).entry(ref);
            if (e != null && e.belief("known") != null && Boolean.TRUE.equals(e.belief("known").value())) continue;
            (where == null ? anywhere : pool).add(new Object[] {"line", ref});
        }
        if (pool.isEmpty()) pool = anywhere;
        if (pool.isEmpty()) return null;
        Object[] drawn = pool.get(knowitall.rand.XorShift32.stream(seed ^ (seed >>> 32), 0).below(pool.size()));
        SubjectRef ref = (SubjectRef) drawn[1];
        Subject s = store.subject(ref);
        if (drawn[0].equals("book")) {
            List<SubjectRef> holds = draw(player, books.get(ref.text()), seed);
            if (!readBook(player, ref, holds)) return null;
            return new Recovered("book", ref, s == null ? null : s.names, holds);
        }
        knowledge.learn(player, ref.text(), "known", true, hledjolf.knowitall.api.Source.text(Knowledge.SELF, true));
        Object text = s.fact("text");
        return new Recovered("line", ref, text instanceof String ? (String) text : s.names);
    }

    /** A tags list: each {@code <namespace>:<value>}. */
    private static Set<String> tags(Map<String, Object> m, String where) {
        Set<String> out = new TreeSet<>();
        if (m.get("tags") == null) return out;
        if (!(m.get("tags") instanceof List)) throw new Bad(where + ": tags isn't a list");
        for (Object o : Obj.list(m, "tags")) {
            if (!(o instanceof String) || ((String) o).indexOf(':') <= 0) throw new Bad(where + ": tag " + o + " isn't like topic:local_history");
            out.add((String) o);
        }
        return out;
    }

    /** The book a game item is by itself, or null. */
    public SubjectRef bookOfItem(String item) {
        return item == null ? null : bookItems.get(item);
    }

    /** The item a mod declared to be this book, or null. */
    public String itemOfBook(SubjectRef book) {
        for (Map.Entry<String, SubjectRef> e : bookItems.entrySet()) {
            if (e.getValue().equals(book)) return e.getKey();
        }
        return null;
    }

    // ---- random scraps (LORE-AND-SONGS.md §10.3) -----------------------------------------------------------------

    /** What a pool can give now, in its own order: every line under its sets, and what it names one by one. */
    private List<Pool.Piece> pieces(Pool pool) {
        Map<SubjectRef, Integer> out = new java.util.LinkedHashMap<>();
        for (SubjectRef f : pool.from) {
            Subject s = store.subject(f);
            if (s == null || s.status() != SubjectStatus.PRESENT) continue;
            if (s.set == null) {
                out.putIfAbsent(f, pool.weights.getOrDefault(f.text(), 1));
                continue;
            }
            for (Map.Entry<SubjectRef, Subject> l : knowledge.leaves(s).entrySet()) {
                if (l.getKey().kind() == Kind.TUNE) continue; // a scrap has words; a tune is named by itself
                Integer own = pool.weights.get(l.getKey().text());
                out.putIfAbsent(l.getKey(), own != null ? own : pool.weights.getOrDefault(l.getValue().ref.text(), 1));
            }
        }
        List<Pool.Piece> l = new ArrayList<>();
        for (Map.Entry<SubjectRef, Integer> e : out.entrySet()) l.add(new Pool.Piece(e.getKey(), e.getValue()));
        return l;
    }

    /** The fact a drawn piece teaches: a line or a tune is known by heart, anything else known of. */
    private static String drawnFact(SubjectRef ref) {
        return ref.kind() == Kind.LORE || ref.kind() == Kind.TUNE ? "known" : "exists";
    }

    private boolean has(String player, SubjectRef ref) {
        knowitall.model.Entry e = store.player(player).entry(ref);
        knowitall.model.Belief b = e == null ? null : e.belief(drawnFact(ref));
        return b != null && Boolean.TRUE.equals(b.value());
    }

    /** Everything a teacher could ever teach that's there now. */
    public List<SubjectRef> couldTeach(Teacher t) {
        List<SubjectRef> out = new ArrayList<>();
        for (SubjectRef r : t.teaches) {
            Subject s = store.subject(r);
            if (s != null && s.status() == SubjectStatus.PRESENT) out.add(r);
        }
        for (Pool.Piece p : t.pool == null ? java.util.Collections.<Pool.Piece>emptyList() : pieces(t.pool)) {
            if (p.ref.kind() == Kind.LORE || p.ref.kind() == Kind.TUNE) out.add(p.ref);
        }
        return out;
    }

    /** What a teacher says to a player this time: all it always says, and what it draws. */
    public List<SubjectRef> lesson(String player, Teacher t, long seed) {
        if (t.pool == null) return couldTeach(t);
        List<Pool.Piece> pieces = pieces(t.pool);
        pieces.removeIf(p -> p.ref.kind() != Kind.LORE && p.ref.kind() != Kind.TUNE);
        return Pool.draw(pieces, t.pool.pick, t.pool.lean != null ? t.pool.lean : randomLean, unknownWeight, x -> has(player, x), seed);
    }

    /** Whether any loaded book draws at random. */
    public boolean anyRandom() {
        for (Book b : books.values()) {
            if (!b.pools.isEmpty()) return true;
        }
        return false;
    }

    private boolean anythingNew(String player, Book b) {
        for (Pool pool : b.pools) {
            for (Pool.Piece p : pieces(pool)) {
                if (!has(player, p.ref)) return true;
            }
        }
        return false;
    }

    /** What a random book holds this time, for a player who'll have it (null: nobody in particular). Null for a book with nothing random in it. */
    public List<SubjectRef> draw(String player, Book b, long seed) {
        if (b == null || b.pools.isEmpty()) return null;
        List<SubjectRef> out = new ArrayList<>();
        int i = 0;
        for (Pool pool : b.pools) {
            String lean = player == null ? Pool.EVEN : pool.lean != null ? pool.lean : randomLean;
            for (SubjectRef r : Pool.draw(pieces(pool), pool.pick, lean, unknownWeight, x -> player != null && has(player, x), seed + 7919L * i++)) {
                if (!out.contains(r)) out.add(r);
            }
        }
        return out;
    }

    /**
     * Which lines of its song a scrap holds, counted from 1 through everything it could have held; empty when that says
     * nothing (it draws from things that aren't lines).
     */
    public List<Integer> lineNumbers(Book b, List<SubjectRef> drawn) {
        List<Integer> out = new ArrayList<>();
        if (b == null || drawn == null) return out;
        List<SubjectRef> all = new ArrayList<>();
        for (Pool pool : b.pools) {
            for (Pool.Piece p : pieces(pool)) {
                if (!all.contains(p.ref)) all.add(p.ref);
            }
        }
        for (SubjectRef r : drawn) {
            if (r.kind() != Kind.LORE) return new ArrayList<>();
            if (all.contains(r)) out.add(all.indexOf(r) + 1);
        }
        java.util.Collections.sort(out);
        return out;
    }

    /** What a book teaches when it holds this draw: what it always says, then what was drawn and is still there. */
    public List<Map<String, Object>> teachings(Book b, List<SubjectRef> drawn) {
        List<Map<String, Object>> out = new ArrayList<>(b.teaches);
        for (SubjectRef r : drawn == null ? java.util.Collections.<SubjectRef>emptyList() : drawn) {
            Subject s = store.subject(r);
            if (s == null || s.status() != SubjectStatus.PRESENT) continue;
            Map<String, Object> t = Obj.object();
            t.put("subject", r.text());
            t.put("fact", drawnFact(r));
            t.put("value", true);
            out.add(t);
        }
        return out;
    }

    /** A bundle's teachings and ???s. */
    private void give(String player, Book b, List<SubjectRef> drawn, hledjolf.knowitall.api.Source from) {
        List<Map<String, Object>> teaches = teachings(b, drawn);
        if (!teaches.isEmpty()) {
            hledjolf.knowitall.api.Result res = knowledge.learnBundle(player, teaches, from);
            if (!res.ok()) knowledge.log(b.ref + ": " + res);
        }
        for (Map<String, Object> c : b.creates) knowledge.createUnknown(player, Obj.str(c, "unknown"), Obj.str(c, "hint"), from);
    }

    /**
     * Reading it would teach this player nothing they don't have: they believe all it says, and have every ??? it makes
     * (LORE-AND-SONGS.md §10.3: a scrap they've found before says "You know all of this already"). False for a book that
     * teaches nothing, which is only read.
     */
    public boolean knowsAll(String player, SubjectRef book) {
        return knowsAll(player, book, null);
    }

    /** The same, of a random book that holds this draw. */
    public boolean knowsAll(String player, SubjectRef book, List<SubjectRef> drawn) {
        Book b = books.get(book.text());
        List<Map<String, Object>> teaches = b == null ? null : teachings(b, drawn);
        if (b == null || teaches.isEmpty() && b.creates.isEmpty()) return false;
        for (Map<String, Object> t : teaches) {
            SubjectRef s = SubjectRef.parse(Obj.str(t, "subject"));
            knowitall.model.Entry e = s == null ? null : store.player(player).entry(s);
            knowitall.model.Belief have = e == null ? null : e.belief(Obj.str(t, "fact"));
            Object want = t.get("value");
            if (have == null || !(want instanceof Number && have.value() instanceof Number
                ? ((Number) want).doubleValue() == ((Number) have.value()).doubleValue() : java.util.Objects.equals(want, have.value()))) return false;
        }
        for (Map<String, Object> c : b.creates) {
            SubjectRef s = SubjectRef.parse(Obj.str(c, "unknown"));
            if (s == null || store.player(player).entry(s) == null) return false;
        }
        return true;
    }

    /**
     * A player read a book (CONTRACT.md §7: the CustomAffordances outcome, or any reading): it teaches its bundle as
     * beliefs from the book, tells its odds as priors, creates its ???s, and marks it read. False if no such book.
     */
    public boolean readBook(String player, SubjectRef book) {
        return readBook(player, book, null);
    }

    /** The same, of a random book that holds this draw ({@link #draw}). */
    public boolean readBook(String player, SubjectRef book, List<SubjectRef> drawn) {
        Book b = books.get(book.text());
        if (b == null || knowledge == null) return false;
        hledjolf.knowitall.api.Source from = hledjolf.knowitall.api.Source.text(book.text(), b.trusted);
        give(player, b, drawn, from);
        for (Map<String, Object> o : b.odds) {
            SubjectRef subject = SubjectRef.parse(Obj.str(o, "subject"));
            if (subject == null) continue;
            String key = knowitall.model.Counter.key(subject, Obj.str(o, "action"), null, null);
            knowitall.model.Counter c = store.player(player).counter(key);
            if (c == null) c = new knowitall.model.Counter(subject, Obj.str(o, "action"), null, null, null);
            boolean dup = false;
            for (knowitall.model.Counter.Told t : c.toldOdds()) dup |= t.item.equals(Obj.str(o, "item")) && book.text().equals(t.source.id);
            if (dup) continue;
            c.told(new knowitall.model.Counter.Told(Obj.str(o, "item"), Obj.num(o, "odds", 0),
                new knowitall.model.Source(knowitall.model.SourceType.TEXT, book.text(), b.trusted ? "trusted" : "untrusted", null), TOLD_WEIGHT));
            store.saveCounter(player, c);
            knowledge.touched(player, subject);
        }
        knowledge.learn(player, book.text(), "learned", true, hledjolf.knowitall.api.Source.experience());
        knowledge.deed(player, book, Knowledge.READ);
        fireSteps("readBook", player, book.text());
        return true;
    }

    private static final class Bad extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Bad(String m) {
            super(m);
        }
    }

    /** One parsed file, before it's applied. */
    private static final class Parsed {
        final String mod;
        final String path;
        Map<String, Object> doc;
        final Set<SubjectRef> declares = new TreeSet<>();
        final Set<String> facts = new TreeSet<>();
        final List<String> dormant = new ArrayList<>();

        Parsed(String mod, String path, Map<String, Object> doc) {
            this.mod = mod;
            this.path = path;
            this.doc = doc;
        }
    }

    /** Loads every mod's files and applies what passed. */
    public Report load(List<ModFiles> mods, Time now) {
        Report r = new Report();
        List<Parsed> parsed = new ArrayList<>();
        for (ModFiles m : mods) {
            for (Map.Entry<String, String> f : m.files.entrySet()) {
                String where = m.mod + " knowitall/" + f.getKey();
                try {
                    Map<String, Object> doc = Obj.map(Json.parse(f.getValue()));
                    if (doc == null) throw new Bad("not a JSON object");
                    if (!FORMAT.equals(Obj.str(doc, "format"))) throw new Bad("format isn't " + FORMAT);
                    String v = Obj.str(doc, "format_version", "");
                    if (!v.equals(VERSION) && !v.startsWith("1.")) throw new Bad("format_version " + v + " isn't 1.x");
                    String mod = Obj.str(doc, "mod");
                    if (!m.mod.equals(mod)) throw new Bad("\"mod\" is " + mod + ", but the file is in " + m.mod);
                    Parsed p = new Parsed(m.mod, where, doc);
                    declare(p);
                    parsed.add(p);
                } catch (Bad | Json.JsonException | IllegalArgumentException e) {
                    r.refused.add(where + ": " + e.getMessage());
                }
            }
        }
        Set<SubjectRef> declaredAll = new TreeSet<>();
        for (Parsed p : parsed) declaredAll.addAll(p.declares);
        // A mod may name its own content short (set:christmas_carols): qualify those before checking.
        for (Parsed p : parsed) p.doc = Obj.map(qualify(p.doc, p.mod, declaredAll));
        List<Knowledge.Declared> sources = new ArrayList<>();
        Map<String, List<Knowledge.Declared>> sourcesByMod = new TreeMap<>();
        for (Parsed p : parsed) {
            try {
                check(p, declaredAll);
            } catch (Bad | IllegalArgumentException e) {
                r.refused.add(p.path + ": " + e.getMessage());
                continue;
            }
            List<Knowledge.Declared> mine = apply(p, now, r);
            sources.addAll(mine);
            List<Knowledge.Declared> l = sourcesByMod.get(p.mod);
            if (l == null) {
                l = new ArrayList<>();
                sourcesByMod.put(p.mod, l);
            }
            l.addAll(mine);
            r.loaded.add(p.path);
            for (String d : p.dormant) r.dormant.add(p.path + ": " + d);
        }
        if (knowledge != null) {
            for (Map.Entry<String, List<Knowledge.Declared>> e : sourcesByMod.entrySet()) knowledge.declareSources(e.getKey(), e.getValue());
        }
        r.sources = sources.size();
        Set<String> now2 = new TreeSet<>();
        for (Parsed p : parsed) {
            if (!r.loaded.contains(p.path)) continue;
            for (SubjectRef d : p.declares) now2.add(d.text());
        }
        for (SubjectRef gone : retire(now2)) r.dormant.add(gone + ": no longer declared by any sidecar");
        annotate(now);
        return r;
    }

    /** What the files being loaded say of subjects that aren't their mod's own: subject, then mod, then facts. */
    private final Map<SubjectRef, Map<String, Map<String, Object>>> annotations = new TreeMap<>();

    /** Puts every mod's own facts on others' subjects, once all files are in; takes off those no file gives any more. */
    private void annotate(Time now) {
        for (Subject s : new ArrayList<>(store.subjects())) {
            Map<String, Map<String, Object>> says = annotations.get(s.ref);
            Set<String> mods = new TreeSet<>();
            if (says != null) mods.addAll(says.keySet());
            for (String f : s.current().facts.keySet()) {
                String owner = Subject.factOwner(f);
                if (owner != null && !owner.equals(s.ref.owner()) && s.annotatedBySidecar(owner)) mods.add(owner);
            }
            boolean changed = false;
            for (String mod : mods) {
                changed |= s.annotate(mod, says == null ? null : says.get(mod), now, "sidecar:" + mod);
            }
            if (changed) store.saveSubject(s);
        }
        annotations.clear();
        for (Object[] g : givenNames) {
            Subject s = store.subject((SubjectRef) g[0]);
            if (s == null || s.status() != SubjectStatus.PRESENT) continue;
            List<NameEntry> names;
            try {
                names = NameHistory.read(g[2], s, (String) g[1], false);
            } catch (IllegalArgumentException e) {
                continue; // checked when the file was read; a name another file took since is left out
            }
            if (writeNames(s, names)) store.saveSubject(s);
        }
        givenNames.clear();
    }

    private boolean writeNames(Subject s, List<NameEntry> names) {
        if (knowledge != null) return knowledge.nameHistory().write(s, names);
        boolean changed = false;
        for (NameEntry n : names) {
            if (n.equals(s.nameEntry(n.id))) continue;
            s.putName(n);
            changed = true;
        }
        return changed;
    }

    /** Names the files being loaded give subjects that aren't their mod's own: subject, mod, the entries as written. */
    private final List<Object[]> givenNames = new ArrayList<>();

    /**
     * The document with every short reference to the mod's own content written in full: a string {@code <kind>:<id>}
     * with no {@code /} whose {@code <kind>:<mod>/<id>} some loaded file declares (CONTRACT.md §6: "ids are short for
     * the mod's own content"). Anything else, game ids included, is left as it is.
     */
    static Object qualify(Object o, String mod, Set<SubjectRef> declaredAll) {
        if (o instanceof String) {
            String t = (String) o;
            int colon = t.indexOf(':');
            if (colon <= 0 || t.indexOf('/') >= 0) return t;
            Kind k = Kind.of(t.substring(0, colon));
            String id = t.substring(colon + 1);
            if (k == null || id.isEmpty() || id.indexOf(':') >= 0) return t;
            SubjectRef own;
            try {
                own = SubjectRef.own(k, mod, id);
            } catch (IllegalArgumentException e) {
                return t;
            }
            return declaredAll.contains(own) ? own.text() : t;
        }
        if (o instanceof Map) {
            Map<String, Object> out = new java.util.LinkedHashMap<>();
            for (Map.Entry<String, Object> e : Obj.map(o).entrySet()) {
                Object v = qualify(e.getValue(), mod, declaredAll);
                if (e.getKey().equals("weights") && Obj.map(v) != null) { // the one map keyed by references
                    Map<String, Object> w = new java.util.LinkedHashMap<>();
                    for (Map.Entry<String, Object> x : Obj.map(v).entrySet()) w.put(String.valueOf(qualify(x.getKey(), mod, declaredAll)), x.getValue());
                    v = w;
                }
                out.put(e.getKey(), v);
            }
            return out;
        }
        if (o instanceof List) {
            List<Object> out = new ArrayList<>();
            for (Object x : (List<?>) o) out.add(qualify(x, mod, declaredAll));
            return out;
        }
        return o;
    }

    private static List<Map<String, Object>> objects(Map<String, Object> m, String k, String what) {
        List<Map<String, Object>> out = new ArrayList<>();
        int i = 0;
        for (Object o : Obj.list(m, k)) {
            Map<String, Object> x = Obj.map(o);
            if (x == null) throw new Bad(what + "[" + i + "] isn't an object");
            out.add(x);
            i++;
        }
        return out;
    }

    private static String shortId(Map<String, Object> x, String what) {
        String id = Obj.str(x, "id");
        if (id == null || id.isEmpty() || id.indexOf('/') >= 0 || id.indexOf(':') >= 0) throw new Bad(what + " needs a short id (no / or :), got " + id);
        return id;
    }

    /** First pass: what the file declares as its own. */
    private static void declare(Parsed p) {
        for (Map<String, Object> f : objects(p.doc, "facts", "facts")) {
            String key = Obj.str(f, "key");
            if (key == null || key.isEmpty() || key.indexOf('/') >= 0) throw new Bad("facts: a fact needs a short key, got " + key);
            p.facts.add(key);
        }
        for (Map<String, Object> s : objects(p.doc, "subjects", "subjects")) {
            if (s.get("subject") != null) continue; // somebody else's: only facts of the mod's own
            Kind kind = Kind.of(Obj.str(s, "kind", ""));
            if (kind == null) throw new Bad("subjects: " + Obj.str(s, "id") + " has no known kind");
            p.declares.add(SubjectRef.own(kind, p.mod, shortId(s, "subjects")));
        }
        for (Map<String, Object> s : objects(p.doc, "sets", "sets")) p.declares.add(SubjectRef.own(Kind.SET, p.mod, shortId(s, "sets")));
        for (Map<String, Object> b : objects(p.doc, "books", "books")) p.declares.add(SubjectRef.own(Kind.BOOK, p.mod, shortId(b, "books")));
    }

    /** A full reference that must resolve: a game id or another mod's subject that exists, or one of ours. */
    private SubjectRef ref(Parsed p, Object text, String where, Set<SubjectRef> declaredAll) {
        SubjectRef r = text instanceof String ? SubjectRef.parse((String) text) : null;
        if (r == null) throw new Bad(where + ": not a subject reference: " + text);
        String owner = r.owner();
        if (owner != null && !owner.equals(p.mod) && !installed.test(owner)) {
            p.dormant.add(where + " names " + r + " (" + owner + " isn't installed)");
            return null;
        }
        if (store.subject(r) == null && !declaredAll.contains(r)) throw new Bad(where + ": no such subject " + r);
        return r;
    }

    /** Second pass: every reference resolves, every value has the right shape. */
    private void check(Parsed p, Set<SubjectRef> declaredAll) {
        if (p.doc.get("learning") != null) {
            if (Obj.map(p.doc, "learning") == null) throw new Bad("learning isn't an object");
            Learning.parse(Obj.map(p.doc, "learning"));
        }
        for (Map<String, Object> f : objects(p.doc, "facts", "facts")) {
            String type = Obj.str(f, "type", "");
            if (!Arrays.asList("bool", "int", "number", "range", "key", "ref", "position").contains(type)) throw new Bad("facts: " + Obj.str(f, "key") + " has type " + type);
        }
        for (Map<String, Object> s : objects(p.doc, "subjects", "subjects")) {
            if (s.get("subject") != null) {
                checkAnnotation(p, s, declaredAll);
                continue;
            }
            String where = "subjects." + Obj.str(s, "id");
            checkDisplay(s, where);
            if (s.get("nameHistory") != null) names(p, s, null, true, where);
            if (s.get("parent") != null) ref(p, s.get("parent"), where + ".parent", declaredAll);
            if (!tags(s, where).isEmpty() && !"lore".equals(Obj.str(s, "kind"))) throw new Bad(where + ": only a lore subject takes tags");
            where(s, where);
            Map<String, Object> facts = Obj.map(s, "facts");
            if (facts != null) {
                for (String key : facts.keySet()) ownFact(p, factKey(p, key, where), where);
            }
        }
        for (Map<String, Object> s : objects(p.doc, "sets", "sets")) {
            String where = "sets." + Obj.str(s, "id");
            checkDisplay(s, where);
            boolean hasList = s.get("members") != null;
            Map<String, Object> from = Obj.map(s, "membersFrom");
            if (hasList == (from != null)) throw new Bad(where + ": give members or membersFrom, one of them");
            for (Object m : Obj.list(s, "members")) ref(p, m, where + ".members", declaredAll);
            if (from != null) {
                for (Object m : Obj.list(from, "drops-of")) ref(p, m, where + ".membersFrom.drops-of", declaredAll);
                if (from.get("kind") != null && Kind.of(Obj.str(from, "kind", "")) == null) throw new Bad(where + ".membersFrom: unknown kind");
                if ((from.get("kind") == null) != (from.get("match") == null)) throw new Bad(where + ".membersFrom: kind and match go together");
            }
            String by = Obj.str(s, "collectedBy", "pickup");
            if (!COLLECTED_BY.contains(by)) throw new Bad(where + ": collectedBy " + by);
            String progress = Obj.str(s, "progress", "shallow");
            if (!progress.equals("shallow") && !progress.equals("deep")) throw new Bad(where + ": progress " + progress + " isn't shallow or deep");
            if (s.get("revealMembersAsUnknown") != null && !(s.get("revealMembersAsUnknown") instanceof Boolean)) throw new Bad(where + ": revealMembersAsUnknown isn't true or false");
            // A song's pace when it's sung or read aloud (CONTRACT.md §14): seconds a line, and the pause after a verse.
            for (String pace : new String[] {"seconds_per_line", "seconds_between_verses"}) {
                if (s.get(pace) == null) continue;
                double d = s.get(pace) instanceof Number ? ((Number) s.get(pace)).doubleValue() : -1;
                double least = pace.equals("seconds_per_line") ? 0.5 : 0;
                if (!(d >= least && d <= 60)) throw new Bad(where + ": " + pace + " isn't a number of seconds from " + (least == 0 ? "0" : "0.5") + " to 60");
            }
            if (s.get("order") != null) {
                if (!hasList) throw new Bad(where + ": order needs a members list");
                List<Object> members = Obj.list(s, "members");
                for (Object o : Obj.list(s, "order")) {
                    if (!members.contains(o)) throw new Bad(where + ".order: " + o + " isn't one of the members");
                }
            }
            for (Object m : Obj.list(s, "members")) {
                SubjectRef r = m instanceof String ? SubjectRef.parse((String) m) : null;
                if (r != null && r.equals(SubjectRef.own(Kind.SET, p.mod, Obj.str(s, "id")))) throw new Bad(where + ": a set can't be its own member");
            }
            String spoiler = Obj.str(s, "spoiler");
            if (spoiler != null && !spoiler.equals("none") && !spoiler.equals("members-hidden-until-known")) throw new Bad(where + ": spoiler " + spoiler);
            for (String c : new String[] {"reveal", "revealTotal"}) {
                if (s.get(c) != null) condition(s.get(c), where + "." + c);
            }
            if (s.get("onComplete") != null) {
                Map<String, Object> oc = Obj.map(s, "onComplete");
                if (oc == null) throw new Bad(where + ".onComplete isn't an object");
                for (String k : oc.keySet()) {
                    if (!k.equals("teaches") && !k.equals("creates") && !k.equals("recognition")) throw new Bad(where + ".onComplete: " + k + " isn't teaches, creates or recognition");
                }
                if (oc.get("recognition") != null) {
                    try {
                        Recognition.parse(oc.get("recognition"));
                        Map<String, Object> rm = oc.get("recognition") instanceof Map ? Obj.map(oc.get("recognition")) : null;
                        for (Object x : Obj.list(rm == null ? Obj.object() : rm, "commands")) {
                            if (Obj.map(x).get("if") != null) condition(Obj.map(x).get("if"), where + ".onComplete.recognition.commands.if");
                        }
                    } catch (IllegalArgumentException e) {
                        throw new Bad(where + ".onComplete.recognition: " + e.getMessage());
                    }
                }
                bundle(p, oc, where + ".onComplete", declaredAll);
            }
        }
        for (Map<String, Object> s : objects(p.doc, "sources", "sources")) {
            String where = "sources." + Obj.str(s, "item");
            ref(p, s.get("item"), where + ".item", declaredAll);
            ref(p, s.get("from"), where + ".from", declaredAll);
            String action = Obj.str(s, "action");
            if (action == null || action.isEmpty() || action.indexOf('|') >= 0) throw new Bad(where + ": needs an action label");
            if (Obj.str(s, "method") == null) throw new Bad(where + ": needs a method display key");
            double odds = Obj.num(s, "odds", 0);
            if (odds < 0 || odds > 1) throw new Bad(where + ": odds " + odds);
        }
        for (Map<String, Object> b : objects(p.doc, "books", "books")) {
            String where = "books." + Obj.str(b, "id");
            String trust = Obj.str(b, "trust", "trusted");
            if (!trust.equals("trusted") && !trust.equals("untrusted")) throw new Bad(where + ": trust " + trust);
            if (!LOOKS.contains(Obj.str(b, "look", "book"))) throw new Bad(where + ": look " + b.get("look") + " isn't book, scroll or sheet");
            tags(b, where);
            where(b, where);
            for (Map<String, Object> t : taught(b, where + ".teaches")) {
                if (!Pool.is(t)) continue;
                for (Object f : Pool.named(t)) ref(p, f, where + ".teaches.from", declaredAll);
                try {
                    Pool.parse(t);
                } catch (IllegalArgumentException e) {
                    throw new Bad(where + ".teaches: " + e.getMessage());
                }
            }
            if (b.get("text") != null && Obj.str(b, "text") == null) throw new Bad(where + ": text isn't a language key");
            if (b.get("item") != null && SubjectRef.parse("item:" + b.get("item")) == null) throw new Bad(where + ": item " + b.get("item"));
            bundle(p, b, where, declaredAll);
            for (Map<String, Object> o : objects(b, "odds", where + ".odds")) {
                ref(p, o.get("subject"), where + ".odds", declaredAll);
                if (Obj.str(o, "action") == null || Obj.str(o, "item") == null) throw new Bad(where + ".odds: needs action and item");
                double v = Obj.num(o, "odds", -1);
                if (v < 0 || v > 1) throw new Bad(where + ".odds: odds " + v);
            }
        }
        for (Map<String, Object> t : objects(p.doc, "teachers", "teachers")) teacher(p, t, declaredAll);
        for (Map<String, Object> u : objects(p.doc, "unknowns", "unknowns")) {
            Map<String, Object> when = Obj.map(u, "when");
            if (when == null || when.size() != 1) throw new Bad("unknowns: when needs exactly one of readBook, identified, collected");
            String trigger = when.keySet().iterator().next();
            if (!Arrays.asList("readBook", "identified", "collected").contains(trigger)) throw new Bad("unknowns: trigger " + trigger + " isn't one of the fixed three");
            ref(p, when.get(trigger), "unknowns.when." + trigger, declaredAll);
            for (Map<String, Object> c : objects(u, "creates", "unknowns.creates")) {
                ref(p, c.get("unknown"), "unknowns.creates", declaredAll);
                if (Obj.str(c, "hint") == null) throw new Bad("unknowns.creates: needs a hint key");
            }
        }
    }

    /** One of {@code teachers}: its own shape, and that everything it names is there. */
    private void teacher(Parsed p, Map<String, Object> m, Set<SubjectRef> declaredAll) {
        String id = shortId(m, "teachers");
        String where = "teachers." + id;
        Teacher t;
        try {
            t = Teacher.parse(p.mod + "/" + id, m);
        } catch (IllegalArgumentException e) {
            throw new Bad(where + ": " + e.getMessage());
        }
        for (SubjectRef r : t.teaches) ref(p, r.text(), where + ".teaches", declaredAll);
        for (SubjectRef r : t.pool == null ? java.util.Collections.<SubjectRef>emptyList() : t.pool.from) ref(p, r.text(), where + ".teaches.from", declaredAll);
        for (Teacher.From f : t.from) {
            for (SubjectRef r : f.creatures) ref(p, r.text(), where + ".from.creature", declaredAll);
        }
        if (m.get("when") != null) condition(m.get("when"), where + ".when");
    }

    /** A bundle's {@code teaches} and {@code creates} (a book's, or a set's {@code onComplete}). */
    private void bundle(Parsed p, Map<String, Object> b, String where, Set<SubjectRef> declaredAll) {
        for (Map<String, Object> t : taught(b, where + ".teaches")) {
            if (Pool.is(t)) {
                if (!where.startsWith("books.")) throw new Bad(where + ".teaches: only a book draws at random");
                continue;
            }
            ref(p, t.get("subject"), where + ".teaches", declaredAll);
            if (Obj.str(t, "fact") == null || !t.containsKey("value")) throw new Bad(where + ".teaches: needs fact and value");
            factKey(p, Obj.str(t, "fact"), where);
        }
        for (Map<String, Object> c : objects(b, "creates", where + ".creates")) {
            ref(p, c.get("unknown"), where + ".creates", declaredAll);
            if (Obj.str(c, "hint") == null) throw new Bad(where + ".creates: needs a hint key");
        }
    }

    /** A bundle's {@code teaches}: a list, or one draw by itself. */
    private static List<Map<String, Object>> taught(Map<String, Object> b, String what) {
        Map<String, Object> one = Obj.map(b.get("teaches"));
        return one == null ? objects(b, "teaches", what) : java.util.Collections.singletonList(one);
    }

    /** Checks {@code where}, which narrows what a tag offers, so it's nothing without one. */
    private static void where(Map<String, Object> m, String where) {
        if (m.get("where") == null) return;
        if (tags(m, where).isEmpty()) throw new Bad(where + ": where does nothing without tags");
        try {
            Where.parse(m.get("where"));
        } catch (IllegalArgumentException e) {
            throw new Bad(where + ": " + e.getMessage());
        }
    }

    /** A bundle's teachings with their fact keys in full. */
    private static List<Map<String, Object>> teachings(Parsed p, Map<String, Object> b) {
        List<Map<String, Object>> teaches = new ArrayList<>();
        for (Map<String, Object> t : taught(b, "teaches")) {
            if (Pool.is(t)) continue;
            Map<String, Object> x = Obj.object();
            x.put("subject", t.get("subject"));
            x.put("fact", factKey(p, Obj.str(t, "fact"), "teaches"));
            x.put("value", t.get("value"));
            teaches.add(x);
        }
        return teaches;
    }

    /** CommandDeck's condition shape, so far as it can be seen here: a type, and for all, any and not, what they're of. */
    private static void condition(Object o, String where) {
        Map<String, Object> m = o instanceof Map ? Obj.map(o) : null;
        if (m == null) throw new Bad(where + " isn't a condition object");
        String type = Obj.str(m, "type");
        if (type == null) {
            throw new Bad(where + ": a condition needs a type" + (m.containsKey("any") || m.containsKey("all") ? " (write {\"type\": \"any\", \"of\": [...]})" : ""));
        }
        if (type.equals("not")) condition(m.get("of"), where + ".of");
        if (!type.equals("any") && !type.equals("all")) return;
        if (!(m.get("of") instanceof List) || Obj.list(m, "of").isEmpty()) throw new Bad(where + ": " + type + " needs a list, of");
        for (Object x : Obj.list(m, "of")) condition(x, where + ".of");
    }

    /** A true value is the fact's owner's to give: a core fact on the mod's own subject, or a fact of the mod's own. */
    private static void ownFact(Parsed p, String key, String where) {
        String owner = Subject.factOwner(key);
        if (owner != null && !owner.equals(p.mod)) throw new Bad(where + ": " + key + " is " + owner + "'s fact, so its true value isn't this mod's to give");
    }

    /** {@code {"subject": "people:trork", "facts": {...}}}: the mod's own declared facts, true of somebody else's subject (§12.3). */
    private void checkAnnotation(Parsed p, Map<String, Object> s, Set<SubjectRef> declaredAll) {
        String where = "subjects[" + s.get("subject") + "]";
        SubjectRef r = ref(p, s.get("subject"), where, declaredAll);
        for (String k : s.keySet()) {
            if (!k.equals("subject") && !k.equals("facts") && !k.equals("nameHistory")) {
                throw new Bad(where + ": " + k + " isn't this mod's to say; a subject that isn't its own takes only facts and given names");
            }
        }
        if (r != null && p.mod.equals(r.owner())) throw new Bad(where + ": that's this mod's own subject; declare it with id and kind");
        if (s.get("nameHistory") != null) names(p, s, r == null ? null : store.subject(r), false, where);
        Map<String, Object> facts = Obj.map(s, "facts");
        if (facts == null || facts.isEmpty()) {
            if (s.get("nameHistory") != null) return;
            throw new Bad(where + ": which facts?");
        }
        for (String key : facts.keySet()) {
            String full = factKey(p, key, where);
            if (!p.mod.equals(Subject.factOwner(full))) throw new Bad(where + ": " + key + " isn't a fact this mod declares, so its true value isn't this mod's to give");
        }
    }

    /** A subject's {@code nameHistory} (format 1.2, CONTRACT.md §12.7), read and checked. */
    private static List<NameEntry> names(Parsed p, Map<String, Object> s, Subject on, boolean own, String where) {
        try {
            return NameHistory.read(s.get("nameHistory"), on, p.mod, own);
        } catch (IllegalArgumentException e) {
            throw new Bad(where + ".nameHistory: " + e.getMessage());
        }
    }

    private static void checkDisplay(Map<String, Object> s, String where) {
        String d = Obj.str(s, "display");
        if (d != null && Display.of(d) == null) throw new Bad(where + ": display " + d);
    }

    /** A fact key: a core key, one this file declares (short), or another mod's in full. */
    private static String factKey(Parsed p, String key, String where) {
        if (key == null) throw new Bad(where + ": a fact needs a key");
        if (CORE_FACTS.contains(key)) return key;
        if (p.facts.contains(key)) return p.mod + "/" + key;
        if (key.indexOf('/') > 0) return key;
        throw new Bad(where + ": fact " + key + " isn't a core fact, and the file doesn't declare it");
    }

    private List<Knowledge.Declared> apply(Parsed p, Time now, Report r) {
        String src = "sidecar:" + p.mod;
        if (p.doc.get("learning") != null) learning.put(p.mod, Learning.parse(Obj.map(p.doc, "learning")));
        for (Map<String, Object> s : objects(p.doc, "subjects", "subjects")) {
            Map<String, Object> facts = new TreeMap<>();
            Map<String, Object> given = Obj.map(s, "facts");
            if (given != null) {
                for (Map.Entry<String, Object> f : given.entrySet()) facts.put(factKey(p, f.getKey(), "subjects"), f.getValue());
            }
            if (s.get("subject") != null) {
                SubjectRef on = SubjectRef.parse(Obj.str(s, "subject"));
                if (given != null) annotations.computeIfAbsent(on, x -> new TreeMap<>()).computeIfAbsent(p.mod, x -> new TreeMap<>()).putAll(facts);
                if (s.get("nameHistory") != null) givenNames.add(new Object[] {on, p.mod, s.get("nameHistory")});
                continue;
            }
            SubjectRef ref = SubjectRef.own(Kind.of(Obj.str(s, "kind", "")), p.mod, Obj.str(s, "id"));
            Subject sub = upsert(ref, p.mod, facts, src, now);
            sub.names = Obj.str(s, "names");
            if (s.get("nameHistory") != null) writeNames(sub, names(p, s, sub, true, "subjects." + Obj.str(s, "id")));
            Set<String> tags = tags(s, "subjects");
            if (tags.isEmpty()) loreTags.remove(ref.text());
            else loreTags.put(ref.text(), tags);
            Where where = Where.parse(s.get("where"));
            if (where == null) loreWhere.remove(ref.text());
            else loreWhere.put(ref.text(), where);
            sub.display = Display.of(Obj.str(s, "display", "journal"));
            sub.parent = s.get("parent") == null ? null : SubjectRef.parse(Obj.str(s, "parent"));
            store.saveSubject(sub);
            r.subjects++;
        }
        for (Map<String, Object> s : objects(p.doc, "sets", "sets")) {
            SubjectRef ref = SubjectRef.own(Kind.SET, p.mod, Obj.str(s, "id"));
            Subject sub = upsert(ref, p.mod, null, src, now);
            sub.names = Obj.str(s, "names");
            sub.display = Display.of(Obj.str(s, "display", "journal"));
            sub.spoiler = Obj.str(s, "spoiler");
            Map<String, Object> def = Obj.object();
            for (String k : SET_KEYS) {
                if (s.get(k) != null) def.put(k, s.get(k));
            }
            sub.set = def;
            store.saveSubject(sub);
            Map<String, Object> oc = Obj.map(s, "onComplete");
            if (oc != null) completions.put(ref.text(), new Book(ref, true, teachings(p, oc), objects(oc, "creates", "creates"), new ArrayList<Map<String, Object>>()));
            else completions.remove(ref.text());
            if (oc != null && oc.get("recognition") != null) recognitions.put(ref.text(), Recognition.parse(oc.get("recognition")));
            else recognitions.remove(ref.text());
            r.sets++;
        }
        for (Map<String, Object> b : objects(p.doc, "books", "books")) {
            SubjectRef ref = SubjectRef.own(Kind.BOOK, p.mod, Obj.str(b, "id"));
            Subject sub = upsert(ref, p.mod, null, src, now);
            sub.names = Obj.str(b, "names");
            store.saveSubject(sub);
            Book book = new Book(ref, !"untrusted".equals(Obj.str(b, "trust")), teachings(p, b), objects(b, "creates", "creates"), objects(b, "odds", "odds"));
            book.look = Obj.str(b, "look", "book");
            book.text = Obj.str(b, "text");
            book.tags.addAll(tags(b, "books"));
            book.where = Where.parse(b.get("where"));
            for (Map<String, Object> t : taught(b, "teaches")) {
                if (Pool.is(t)) book.pools.add(Pool.parse(t));
            }
            books.put(ref.text(), book);
            if (b.get("item") != null) bookItems.put(SubjectRef.parse("item:" + b.get("item")).id(), ref);
            r.books++;
        }
        for (Map<String, Object> u : objects(p.doc, "unknowns", "unknowns")) {
            Map<String, Object> when = Obj.map(u, "when");
            String trigger = when.keySet().iterator().next();
            SubjectRef on = SubjectRef.parse(String.valueOf(when.get(trigger)));
            if (on != null) steps.add(new Step(trigger, on, objects(u, "creates", "creates")));
        }
        for (Map<String, Object> t : objects(p.doc, "teachers", "teachers")) {
            Teacher x = Teacher.parse(p.mod + "/" + Obj.str(t, "id"), t);
            teachers.put(x.id, x);
        }
        List<Knowledge.Declared> out = new ArrayList<>();
        for (Map<String, Object> s : objects(p.doc, "sources", "sources")) {
            SubjectRef item = SubjectRef.parse(Obj.str(s, "item"));
            SubjectRef from = SubjectRef.parse(Obj.str(s, "from"));
            if (item == null || from == null) continue;
            out.add(new Knowledge.Declared(item, from, Obj.str(s, "action"), Obj.str(s, "method"), s.get("odds") == null ? -1 : Obj.num(s, "odds", -1), p.mod));
        }
        return out;
    }

    /** The mod's own subject, made or given a new State when its facts changed. */
    private Subject upsert(SubjectRef ref, String mod, Map<String, Object> facts, String src, Time now) {
        Subject s = store.subject(ref);
        if (s == null) return new Subject(ref, mod, SubjectStatus.PRESENT, new State(now, Change.APPEARED, facts, src));
        Map<String, Object> all = s.keeping(facts, mod);
        if (s.status() != SubjectStatus.PRESENT) {
            s.setStatus(SubjectStatus.PRESENT);
            s.add(new State(now, Change.APPEARED, all, src));
        } else if (!s.current().facts.equals(all)) {
            s.add(new State(now, Change.CHANGED, all, src));
        }
        return s;
    }

    /** Subjects a sidecar declared before that no loaded file declares now go dormant (a mod removed, a file changed). */
    public List<SubjectRef> retire(Set<String> declaringNow) {
        List<SubjectRef> gone = new ArrayList<>();
        for (Subject s : new ArrayList<>(store.subjects())) {
            String src = s.states().get(0).source;
            if (!src.startsWith("sidecar:") || s.status() != SubjectStatus.PRESENT || declaringNow.contains(s.ref.text())) continue;
            s.setStatus(SubjectStatus.DORMANT);
            store.saveSubject(s);
            gone.add(s.ref);
        }
        return gone;
    }
}
