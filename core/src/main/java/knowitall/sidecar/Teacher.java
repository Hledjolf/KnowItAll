package knowitall.sidecar;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import knowitall.engine.Knowledge;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.json.Json;
import knowitall.json.Obj;

/**
 * Something in the world that teaches by being there (LORE-AND-SONGS.md §10.2; format 1.4, {@code teachers}): a place,
 * creatures near one another, or a block that's looked at. What it has taught, and when it may again, is the engine's.
 */
public final class Teacher {
    /** A source's id begins with this when a teacher taught it. */
    public static final String SOURCE = "teacher:";
    static final List<String> KEYS = Collections.unmodifiableList(Arrays.asList("id", "names", "teaches", "by", "from", "when", "every", "chance", "once", "line"));
    static final int MOST_WITHIN = 64;

    /** One way of being where it teaches: everything it says must hold. */
    public static final class From {
        /** The region, the kind of place or the depth, or null for anywhere. */
        public final Where where;
        /** Creatures, peoples or sets of creatures, one by one; empty for none needed. */
        public final List<SubjectRef> creatures;
        public final int atLeast;
        public final int within;
        /** Patterns of block ids it's read from; empty for a teacher that's heard or read by being there. */
        public final List<String> blocks;

        From(Where where, List<SubjectRef> creatures, int atLeast, int within, List<String> blocks) {
            this.where = where;
            this.creatures = creatures;
            this.atLeast = atLeast;
            this.within = within;
            this.blocks = blocks;
        }

        public boolean at(Where.Spot spot) {
            return where == null || where.holds(spot);
        }

        public boolean block(SubjectRef block) {
            for (String b : blocks) {
                if (block != null && block.kind() == Kind.BLOCK && Knowledge.glob(b, block.id())) return true;
            }
            return false;
        }
    }

    /** {@code <mod>/<id>}. */
    public final String id;
    /** Its name's language key, for "where did I learn that", or null. */
    public String names;
    /** Lines and tunes it teaches every time. */
    public final List<SubjectRef> teaches = new ArrayList<>();
    /** Lines it draws from each time, or null. */
    public Pool pool;
    /** Read, so known at once; else heard, one hearing at a time. */
    public boolean read;
    /** Any one of these; empty for anywhere. */
    public final List<From> from = new ArrayList<>();
    /** CommandDeck's condition, as JSON, or null. */
    public String when;
    /** Seconds between one time and the next for the same player. */
    public int every = 60;
    /** How likely each time is to teach. */
    public double chance = 1;
    /** Teaches each player once, whatever else it could have said. */
    public boolean once;
    /** What the player is told as it teaches: a language key, or null. */
    public String line;

    Teacher(String id) {
        this.id = id;
    }

    /** It's looked at, not come near. */
    public boolean ofBlock() {
        return !from.isEmpty() && !from.get(0).blocks.isEmpty();
    }

    /** What its lessons' source says. */
    public String source() {
        return SOURCE + id;
    }

    /** Throws, in words, when it isn't one. Whether what it names is there is the caller's to check. */
    public static Teacher parse(String id, Map<String, Object> m) {
        for (String k : m.keySet()) {
            if (!KEYS.contains(k)) throw new IllegalArgumentException("a teacher has no " + k);
        }
        Teacher t = new Teacher(id);
        t.names = key(m, "names");
        t.line = key(m, "line");
        String by = Obj.str(m, "by");
        if (!"hear".equals(by) && !"read".equals(by)) throw new IllegalArgumentException("by is hear or read");
        t.read = by.equals("read");
        teaches(t, m.get("teaches"));
        Object f = m.get("from");
        for (Object o : f == null ? Collections.emptyList() : f instanceof List ? (List<?>) f : Collections.singletonList(f)) t.from.add(from(o, t.read));
        if (f != null && t.from.isEmpty()) throw new IllegalArgumentException("from is empty");
        for (From x : t.from) {
            if (x.blocks.isEmpty() == t.ofBlock()) throw new IllegalArgumentException("a teacher is a block to look at or somewhere to be, not both");
        }
        if (m.get("when") != null) t.when = Json.write(m.get("when"));
        if (t.from.isEmpty() && t.when == null) throw new IllegalArgumentException("needs from or when, or it would teach everybody everywhere");
        if (t.ofBlock() && (m.containsKey("every") || m.containsKey("chance"))) throw new IllegalArgumentException("every and chance are for what's heard or come upon; a block teaches each time it's looked at");
        if (m.containsKey("every")) t.every = whole(m, "every", 5, 86400);
        if (m.containsKey("chance")) {
            t.chance = Obj.num(m, "chance", -1);
            if (!(t.chance > 0 && t.chance <= 1)) throw new IllegalArgumentException("chance is more than 0, and at most 1");
        }
        if (m.containsKey("once")) {
            if (!(m.get("once") instanceof Boolean)) throw new IllegalArgumentException("once isn't true or false");
            t.once = Boolean.TRUE.equals(m.get("once"));
            if (t.once && !t.read) throw new IllegalArgumentException("once is for what's read: one hearing alone wouldn't teach a line");
        }
        return t;
    }

    private static void teaches(Teacher t, Object o) {
        Map<String, Object> draw = o instanceof Map ? Obj.map(o) : null;
        if (draw != null && Pool.is(draw)) {
            t.pool = Pool.parse(draw);
            for (SubjectRef r : t.pool.from) {
                if (r.kind() != Kind.LORE && r.kind() != Kind.TUNE && r.kind() != Kind.SET) throw new IllegalArgumentException("a teacher teaches lines and tunes, not " + r);
            }
            return;
        }
        if (!(o instanceof List) || ((List<?>) o).isEmpty()) throw new IllegalArgumentException("teaches is a list of lines and tunes, or a draw: {\"from\": ...}");
        for (Object x : (List<?>) o) {
            SubjectRef r = x instanceof String ? SubjectRef.parse((String) x) : null;
            if (r == null || r.kind() != Kind.LORE && r.kind() != Kind.TUNE) throw new IllegalArgumentException("teaches: not a line or a tune: " + x);
            t.teaches.add(r);
        }
    }

    private static From from(Object o, boolean read) {
        Map<String, Object> m = o instanceof Map ? Obj.map(o) : null;
        if (m == null || m.isEmpty()) throw new IllegalArgumentException("from needs place, region, underground, creature or block");
        Map<String, Object> where = Obj.object();
        for (Map.Entry<String, Object> e : m.entrySet()) {
            String k = e.getKey();
            if (Where.KEYS.contains(k)) where.put(k, e.getValue());
            else if (!Arrays.asList("creature", "atLeast", "within", "block").contains(k)) throw new IllegalArgumentException("from has no " + k);
        }
        List<SubjectRef> creatures = new ArrayList<>();
        for (String s : texts(m, "creature")) {
            SubjectRef r = SubjectRef.parse(s);
            if (r == null || r.kind() != Kind.CREATURE && r.kind() != Kind.PEOPLE && r.kind() != Kind.SET) throw new IllegalArgumentException("from.creature: not a creature, a people or a set: " + s);
            creatures.add(r);
        }
        if (creatures.isEmpty() && (m.containsKey("atLeast") || m.containsKey("within"))) throw new IllegalArgumentException("atLeast and within go with creature");
        List<String> blocks = new ArrayList<>();
        for (String s : texts(m, "block")) blocks.add(s.startsWith("block:") ? s.substring(6) : s);
        if (!blocks.isEmpty() && !read) throw new IllegalArgumentException("a block is read, not heard");
        return new From(where.isEmpty() ? null : Where.parse(where), creatures, m.containsKey("atLeast") ? whole(m, "atLeast", 1, 50) : 1,
            m.containsKey("within") ? whole(m, "within", 1, MOST_WITHIN) : 24, blocks);
    }

    private static List<String> texts(Map<String, Object> m, String key) {
        if (!m.containsKey(key)) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        for (Object o : m.get(key) instanceof List ? (List<?>) m.get(key) : Collections.singletonList(m.get(key))) {
            if (!(o instanceof String) || ((String) o).isEmpty()) throw new IllegalArgumentException("from." + key + " is a name, or a list of them");
            out.add((String) o);
        }
        if (out.isEmpty()) throw new IllegalArgumentException("from." + key + " is empty");
        return out;
    }

    private static String key(Map<String, Object> m, String k) {
        if (m.get(k) != null && Obj.str(m, k) == null) throw new IllegalArgumentException(k + " isn't a language key");
        return Obj.str(m, k);
    }

    private static int whole(Map<String, Object> m, String k, int least, int most) {
        double v = Obj.num(m, k, least - 1);
        if (v != Math.rint(v) || v < least || v > most) throw new IllegalArgumentException(k + " is a whole number from " + least + " to " + most);
        return (int) v;
    }
}
