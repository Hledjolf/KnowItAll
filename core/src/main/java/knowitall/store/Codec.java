package knowitall.store;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import knowitall.id.SubjectRef;
import knowitall.json.Obj;
import knowitall.model.Belief;
import knowitall.model.Change;
import knowitall.model.Counter;
import knowitall.model.Display;
import knowitall.model.Entry;
import knowitall.model.Forgotten;
import knowitall.model.Identity;
import knowitall.model.NameEntry;
import knowitall.model.Source;
import knowitall.model.SourceType;
import knowitall.model.State;
import knowitall.model.Subject;
import knowitall.model.SubjectStatus;
import knowitall.model.Time;

/** Records to and from JSON (the store's format, schema {@link Store#SCHEMA}). Keys are written in a fixed order. */
public final class Codec {
    private Codec() {
    }

    /** Thrown when a saved record doesn't read; names what's wrong. */
    public static final class BadRecord extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public BadRecord(String message) {
            super(message);
        }
    }

    static Object time(Time t) {
        if (t == null) return null;
        List<Object> l = new ArrayList<>();
        l.add(t.tick);
        l.add(t.wall);
        return l;
    }

    static Time time(Object o) {
        List<Object> l = Obj.list(o);
        if (l == null) return null;
        if (l.size() != 2 || !(l.get(0) instanceof Long) || !(l.get(1) instanceof Long)) throw new BadRecord("bad time " + o);
        return new Time((Long) l.get(0), (Long) l.get(1));
    }

    static Map<String, Object> forgotten(Forgotten f) {
        Map<String, Object> m = Obj.object();
        m.put("at", time(f.at));
        m.put("by", f.by);
        m.put("what", f.what);
        m.put("entries", (long) f.entries);
        m.put("counters", (long) f.counters);
        return m;
    }

    static Forgotten forgotten(Map<String, Object> m) {
        try {
            return new Forgotten(time(m.get("at")), Obj.str(m, "by"), Obj.str(m, "what"), (int) Obj.lng(m, "entries", 0), (int) Obj.lng(m, "counters", 0));
        } catch (IllegalArgumentException e) {
            throw new BadRecord("bad record of forgetting: " + m);
        }
    }

    static SubjectRef ref(Object o, String what) {
        SubjectRef r = o instanceof String ? SubjectRef.parse((String) o) : null;
        if (r == null) throw new BadRecord("bad " + what + ": " + o);
        return r;
    }

    static <T> T need(T v, String what) {
        if (v == null) throw new BadRecord("missing or bad " + what);
        return v;
    }

    // ---- sources ----

    public static Map<String, Object> source(Source s) {
        Map<String, Object> m = Obj.object();
        m.put("type", s.type.text());
        if (s.id != null) m.put("id", s.id);
        m.put("trust", s.trust);
        if (s.at != null) m.put("at", time(s.at));
        return m;
    }

    public static Source source(Map<String, Object> m) {
        need(m, "source");
        SourceType t = need(SourceType.of(Obj.str(m, "type")), "source type");
        try {
            return new Source(t, Obj.str(m, "id"), Obj.str(m, "trust"), time(m.get("at")));
        } catch (IllegalArgumentException e) {
            throw new BadRecord(e.getMessage());
        }
    }

    // ---- subjects ----

    public static Map<String, Object> subject(Subject s) {
        Map<String, Object> m = Obj.object();
        m.put("ref", s.ref.text());
        m.put("origin", s.origin);
        m.put("status", s.status().text());
        if (s.names != null) m.put("names", s.names);
        m.put("display", s.display.text());
        if (s.spoiler != null) m.put("spoiler", s.spoiler);
        if (s.parent != null) m.put("parent", s.parent.text());
        if (s.set != null) m.put("set", s.set);
        List<Object> states = new ArrayList<>();
        for (State st : s.states()) {
            Map<String, Object> x = Obj.object();
            x.put("since", time(st.since));
            x.put("change", st.change.text());
            x.put("facts", new TreeMap<>(st.facts));
            x.put("source", st.source);
            states.add(x);
        }
        m.put("states", states);
        if (!s.nameHistory().isEmpty()) {
            List<Object> names = new ArrayList<>();
            for (NameEntry n : s.nameHistory()) names.add(n.toMap());
            m.put("nameHistory", names);
        }
        return m;
    }

    public static Subject subject(Map<String, Object> m) {
        need(m, "subject");
        SubjectRef ref = ref(m.get("ref"), "subject ref");
        List<Object> states = Obj.list(m, "states");
        if (states.isEmpty()) throw new BadRecord("subject " + ref + " has no states");
        Subject s = null;
        for (Object o : states) {
            Map<String, Object> x = need(Obj.map(o), "state of " + ref);
            State st;
            try {
                Map<String, Object> facts = Obj.map(x, "facts");
                st = new State(time(x.get("since")), need(Change.of(Obj.str(x, "change")), "change of " + ref), facts, Obj.str(x, "source"));
            } catch (IllegalArgumentException e) {
                throw new BadRecord(ref + ": " + e.getMessage());
            }
            if (s == null) {
                s = new Subject(ref, need(Obj.str(m, "origin"), "origin of " + ref), need(SubjectStatus.of(Obj.str(m, "status")), "status of " + ref), st);
            } else {
                s.add(st);
            }
        }
        s.names = Obj.str(m, "names");
        s.display = need(Display.of(Obj.str(m, "display", "journal")), "display of " + ref);
        s.spoiler = Obj.str(m, "spoiler");
        if (m.get("parent") != null) s.parent = ref(m.get("parent"), "parent of " + ref);
        s.set = Obj.map(m, "set");
        for (Object o : Obj.list(m, "nameHistory")) {
            try {
                s.putName(NameEntry.of(Obj.map(o), null));
            } catch (IllegalArgumentException e) {
                throw new BadRecord(ref + ": name " + e.getMessage());
            }
        }
        return s;
    }

    // ---- entries ----

    public static Map<String, Object> entry(Entry e) {
        Map<String, Object> m = Obj.object();
        m.put("subject", e.subject.text());
        m.put("identity", e.identity.text());
        if (e.hint != null) m.put("hint", e.hint);
        if (e.hintSource != null) m.put("hintSource", source(e.hintSource));
        m.put("display", e.display.text());
        if (e.promotedBy != null) m.put("promotedBy", e.promotedBy);
        m.put("firstLearned", time(e.firstLearned));
        if (e.firstPlace != null) m.put("firstPlace", e.firstPlace.text());
        Map<String, Object> beliefs = Obj.object();
        for (Map.Entry<String, Belief> b : e.beliefs().entrySet()) {
            Map<String, Object> x = Obj.object();
            List<Object> said = new ArrayList<>();
            for (Belief.Said s : b.getValue().said()) {
                Map<String, Object> y = Obj.object();
                y.put("value", s.value);
                y.put("source", source(s.source));
                said.add(y);
            }
            x.put("said", said);
            if (b.getValue().more() > 0) x.put("more", (long) b.getValue().more());
            x.put("learnedAt", time(b.getValue().learnedAt()));
            beliefs.put(b.getKey(), x);
        }
        m.put("beliefs", beliefs);
        if (!e.tags().isEmpty()) {
            List<Object> tags = new ArrayList<>();
            for (Entry.Tag t : e.tags()) {
                Map<String, Object> y = Obj.object();
                y.put("tag", t.tag);
                y.put("owner", t.owner);
                tags.add(y);
            }
            m.put("tags", tags);
        }
        return m;
    }

    public static Entry entry(String player, Map<String, Object> m) {
        need(m, "entry");
        SubjectRef ref = ref(m.get("subject"), "entry subject");
        Entry e = new Entry(player, ref, need(Display.of(Obj.str(m, "display")), "display of " + ref), time(m.get("firstLearned")));
        e.identity = need(Identity.of(Obj.str(m, "identity")), "identity of " + ref);
        e.hint = Obj.str(m, "hint");
        if (Obj.map(m, "hintSource") != null) e.hintSource = source(Obj.map(m, "hintSource"));
        e.promotedBy = Obj.str(m, "promotedBy");
        if (m.get("firstPlace") != null) e.firstPlace = ref(m.get("firstPlace"), "first place of " + ref);
        Map<String, Object> beliefs = Obj.map(m, "beliefs");
        if (beliefs != null) {
            for (Map.Entry<String, Object> b : beliefs.entrySet()) {
                Map<String, Object> x = need(Obj.map(b.getValue()), "belief " + b.getKey() + " of " + ref);
                List<Belief.Said> said = new ArrayList<>();
                for (Object o : Obj.list(x, "said")) {
                    Map<String, Object> y = need(Obj.map(o), "source of " + b.getKey());
                    said.add(new Belief.Said(source(Obj.map(y, "source")), y.get("value")));
                }
                e.putBelief(b.getKey(), Belief.restore(said, (int) Obj.lng(x, "more", 0), time(x.get("learnedAt"))));
            }
        }
        for (Object o : Obj.list(m, "tags")) {
            Map<String, Object> y = need(Obj.map(o), "tag of " + ref);
            e.tag(need(Obj.str(y, "tag"), "tag"), need(Obj.str(y, "owner"), "tag owner"));
        }
        return e;
    }

    // ---- counters ----

    private static Map<String, Object> tallies(Map<String, Counter.Tally> from) {
        Map<String, Object> out = Obj.object();
        for (Map.Entry<String, Counter.Tally> t : from.entrySet()) {
            List<Object> l = new ArrayList<>();
            l.add(t.getValue().seen);
            l.add(t.getValue().total);
            out.put(t.getKey(), l);
        }
        return out;
    }

    private static Counter.Tally tally(Map.Entry<String, Object> t) {
        List<Object> l = Obj.list(t.getValue());
        if (l == null || l.size() != 2 || !(l.get(0) instanceof Long) || !(l.get(1) instanceof Long)) throw new BadRecord("bad tally " + t.getKey());
        return new Counter.Tally((Long) l.get(0), (Long) l.get(1));
    }

    public static Map<String, Object> counter(Counter c) {
        Map<String, Object> m = Obj.object();
        m.put("subject", c.subject.text());
        m.put("action", c.action);
        if (c.place != null) m.put("place", c.place);
        if (c.list != null) m.put("list", c.list);
        if (c.gameVersion != null) m.put("gameVersion", c.gameVersion);
        if (c.hash != null) m.put("hash", c.hash);
        if (!c.foundIn().isEmpty()) m.put("foundIn", new TreeMap<String, Object>(c.foundIn()));
        m.put("trials", c.trials);
        m.put("items", tallies(c.items()));
        if (!c.drifts().isEmpty()) {
            Map<String, Object> w = Obj.object();
            for (Map.Entry<String, double[]> d : c.drifts().entrySet()) {
                List<Object> l = new ArrayList<>();
                l.add(d.getValue()[0]);
                l.add(d.getValue()[1]);
                w.put(d.getKey(), l);
            }
            m.put("drift", w);
        }
        if (!c.fingerprints().isEmpty()) {
            List<Object> under = new ArrayList<>(); // a list: its order is how recently each was met
            for (Map.Entry<String, Counter.Under> u : c.fingerprints().entrySet()) {
                Map<String, Object> y = Obj.object();
                y.put("fingerprint", u.getKey());
                y.put("trials", u.getValue().trials);
                if (!u.getValue().added.isEmpty()) y.put("added", tallies(u.getValue().added));
                under.add(y);
            }
            m.put("under", under);
        }
        if (!c.carriedItems().isEmpty()) m.put("carried", new TreeMap<String, Object>(c.carriedItems()));
        if (!c.toldOdds().isEmpty()) {
            List<Object> told = new ArrayList<>();
            for (Counter.Told t : c.toldOdds()) {
                Map<String, Object> y = Obj.object();
                y.put("item", t.item);
                y.put("odds", t.odds);
                y.put("weight", t.weight);
                y.put("source", source(t.source));
                told.add(y);
            }
            m.put("told", told);
        }
        if (!c.past().isEmpty()) {
            List<Object> past = new ArrayList<>();
            for (Counter p : c.past()) past.add(counter(p));
            m.put("past", past);
        }
        return m;
    }

    public static Counter counter(Map<String, Object> m) {
        need(m, "counter");
        SubjectRef ref = ref(m.get("subject"), "counter subject");
        Counter c;
        try {
            c = new Counter(ref, need(Obj.str(m, "action"), "counter action"), Obj.str(m, "place"), Obj.str(m, "list"), Obj.str(m, "gameVersion"));
        } catch (IllegalArgumentException e) {
            throw new BadRecord(e.getMessage());
        }
        c.trials = Obj.lng(m, "trials", 0);
        c.hash = Obj.str(m, "hash");
        Map<String, Object> foundIn = Obj.map(m, "foundIn");
        if (foundIn != null) {
            for (String where : foundIn.keySet()) c.foundIn(where, Obj.lng(foundIn, where, 0));
        }
        for (Object o : Obj.list(m, "past")) c.putPast(counter(Obj.map(o)));
        Map<String, Object> items = Obj.map(m, "items");
        if (items != null) {
            for (Map.Entry<String, Object> t : items.entrySet()) c.putTally(t.getKey(), tally(t));
        }
        Map<String, Object> drift = Obj.map(m, "drift");
        if (drift != null) {
            for (Map.Entry<String, Object> d : drift.entrySet()) {
                List<Object> l = Obj.list(d.getValue());
                if (l == null || l.size() != 2 || !(l.get(0) instanceof Number) || !(l.get(1) instanceof Number)) throw new BadRecord("bad drift " + d.getKey());
                c.putDrift(d.getKey(), ((Number) l.get(0)).doubleValue(), ((Number) l.get(1)).doubleValue());
            }
        }
        for (Object o : Obj.list(m, "under")) {
            Map<String, Object> y = need(Obj.map(o), "trials under a fingerprint");
            Counter.Under u = new Counter.Under();
            u.trials = Obj.lng(y, "trials", 0);
            Map<String, Object> added = Obj.map(y, "added");
            if (added != null) {
                for (Map.Entry<String, Object> t : added.entrySet()) u.added.put(t.getKey(), tally(t));
            }
            c.putUnder(need(Obj.str(y, "fingerprint"), "fingerprint"), u);
        }
        Map<String, Object> carried = Obj.map(m, "carried");
        if (carried != null) {
            for (Map.Entry<String, Object> t : carried.entrySet()) c.carried(t.getKey(), Obj.lng(carried, t.getKey(), 0));
        }
        for (Object o : Obj.list(m, "told")) {
            Map<String, Object> y = need(Obj.map(o), "told odds");
            c.told(new Counter.Told(need(Obj.str(y, "item"), "told item"), Obj.num(y, "odds", 0), source(Obj.map(y, "source")), Obj.num(y, "weight", 0)));
        }
        return c;
    }
}
