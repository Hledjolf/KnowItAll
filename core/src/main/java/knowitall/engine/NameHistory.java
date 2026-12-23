package knowitall.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import knowitall.id.SubjectRef;
import knowitall.json.Obj;
import knowitall.model.Belief;
import knowitall.model.Entry;
import knowitall.model.NameEntry;
import knowitall.model.Source;
import knowitall.model.Subject;

/**
 * Name histories (CONTRACT.md §12.7), game-neutral. A subject's names are truth, written by its owner (a provider's
 * {@code names}, a sidecar's {@code nameHistory}, Proscenium's names through us), and by other mods as given names; none
 * is ever taken out. What a player knows is per name: the belief {@code name:<id>}, {@code true} while they take it to be
 * its name and {@code "former"} once they've seen it isn't. A player's own name for something is {@code name:custom}.
 * The fact {@code name} is the id they learned last.
 */
public final class NameHistory {
    /** The fact a player learns, valued by an entry's id (or {@code {"custom": text}}). */
    public static final String FACT = "name";
    /** What a player knows of one name: {@code name:<id>}. */
    public static final String KNOWS = "name:";
    /** A player's own name for something. */
    public static final String CUSTOM = KNOWS + "custom";
    /** The value of {@code name:<id>} once the player has seen it's no longer the name. */
    public static final String FORMER = "former";

    private final Knowledge k;

    NameHistory(Knowledge k) {
        this.k = k;
    }

    /** Whether a fact key is name bookkeeping, never shown as a line of its own. */
    public static boolean bookkeeping(String fact) {
        return fact.equals(FACT) || fact.startsWith(KNOWS);
    }

    // ------------------------------------------------------------------ truth

    /**
     * Entries a writer gives, read and checked against the subject (null for one not made yet). {@code own}: the writer
     * owns the subject and may describe it; anyone else only gives names. Throws {@link IllegalArgumentException} saying
     * what's wrong.
     */
    public static List<NameEntry> read(Object given, Subject s, String writer, boolean own) {
        if (!(given instanceof List)) throw new IllegalArgumentException("names is a list of name entries");
        List<NameEntry> out = new ArrayList<>();
        for (Object o : (List<?>) given) {
            NameEntry n = NameEntry.of(Obj.map(o), writer);
            if (n.source.equals(NameEntry.CUSTOM)) throw new IllegalArgumentException(n.id + ": a custom name is a player's own, never written as truth");
            if (!own && !n.source.equals(NameEntry.GIVEN)) throw new IllegalArgumentException(n.id + ": only the subject's owner describes it; others give names");
            NameEntry had = s == null ? null : s.nameEntry(n.id);
            if (had != null && !had.by.equals(n.by)) throw new IllegalArgumentException(n.id + " is " + had.by + "'s name, not " + n.by + "'s");
            for (NameEntry x : out) {
                if (x.id.equals(n.id)) throw new IllegalArgumentException(n.id + " is given twice");
            }
            out.add(n);
        }
        return out;
    }

    /**
     * Puts checked entries on a subject: each in the place of its id, or at the end; what a writer leaves out stays as it
     * was. Then each writer keeps one current name of each source: an older one is ended by the newer. Doesn't save.
     * Returns whether anything changed; tells those whose names refer to it when its current names changed.
     */
    public boolean write(Subject s, List<NameEntry> entries) {
        String before = currents(s);
        boolean changed = false;
        for (NameEntry n : entries) {
            if (n.equals(s.nameEntry(n.id))) continue;
            s.putName(n);
            changed = true;
        }
        changed |= oneEach(s, k.now().tick);
        if (!before.equals(currents(s))) referred(s.ref);
        return changed;
    }

    /** Ends a current name: at {@code at}, replaced by {@code by} (or nothing), for {@code why}. Whether it was current. */
    public boolean end(Subject s, String id, long at, String by, String why) {
        NameEntry n = s.nameEntry(id);
        if (n == null || !n.current()) return false;
        String before = currents(s);
        s.putName(n.ended(at, by, why));
        if (!before.equals(currents(s))) referred(s.ref);
        return true;
    }

    /** Each writer's newest current name of a source stands; the ones before it are ended by it, as renamed. */
    private static boolean oneEach(Subject s, long now) {
        boolean changed = false;
        List<NameEntry> all = new ArrayList<>(s.nameHistory());
        for (int i = all.size() - 1; i >= 0; i--) {
            NameEntry newer = all.get(i);
            if (!newer.current()) continue;
            for (int j = i - 1; j >= 0; j--) {
                NameEntry older = all.get(j);
                if (!older.current() || !older.by.equals(newer.by) || !older.source.equals(newer.source)) continue;
                NameEntry ended = older.ended(newer.from != null ? newer.from : now, newer.id, "renamed");
                all.set(j, ended);
                s.putName(ended);
                changed = true;
            }
        }
        return changed;
    }

    /** The current names in one line, to tell whether they changed. */
    private static String currents(Subject s) {
        StringBuilder b = new StringBuilder();
        for (NameEntry n : s.nameHistory()) {
            if (n.current()) b.append(n.id).append('=').append(n.name).append(';');
        }
        return b.toString();
    }

    /** Every current name that refers to a subject whose current names just changed: its owner may re-describe it. */
    private void referred(SubjectRef renamed) {
        String r = renamed.text();
        for (Subject t : k.store().subjects()) {
            if (t.nameHistory().isEmpty() || t.ref.equals(renamed)) continue;
            for (NameEntry n : t.nameHistory()) {
                if (n.current() && n.refersTo.contains(r)) k.fireNameReference(t.ref, n.id, renamed);
            }
        }
    }

    /** The whole history, as the contract writes it: oldest first. Empty for a subject with none or no such subject. */
    public List<Map<String, Object>> names(SubjectRef ref) {
        Subject s = ref == null ? null : k.store().subject(ref);
        List<Map<String, Object>> out = new ArrayList<>();
        if (s == null) return out;
        // What we wrote for a place of Proscenium's from what it is goes once it has any other name: nobody is told it
        // was ever called that.
        boolean named = false;
        for (NameEntry n : s.nameHistory()) named |= n.current() && !Places.generic(n);
        for (NameEntry n : s.nameHistory()) {
            if (!Places.generic(n) || (n.current() && !named)) out.add(n.toMap());
        }
        return out;
    }

    // ------------------------------------------------------------------ what players know

    /**
     * A player learns the fact {@code name}: an entry's id, or their own name, {@code {"custom": text}} (an empty text
     * takes it away). Returns the change, or null when nothing changed or the value isn't one.
     */
    String learned(String player, SubjectRef ref, Object value, Source s, boolean repeatable) {
        if (value instanceof Map) {
            Object text = Obj.map(value).get("custom");
            if (!(text instanceof String)) return null;
            String t = ((String) text).trim();
            if (t.isEmpty()) return k.revoke(player, ref, CUSTOM) ? "updated" : null;
            String mine = ownName(t);
            return mine == null ? null : k.learnPlain(player, ref, CUSTOM, mine, s);
        }
        if (!(value instanceof String) || ((String) value).isEmpty()) return null;
        String id = (String) value;
        String change = repeatable ? k.importPlain(player, ref, KNOWS + id, Boolean.TRUE, s) : k.learnPlain(player, ref, KNOWS + id, Boolean.TRUE, s);
        String pointer = repeatable ? k.importPlain(player, ref, FACT, id, s) : k.learnPlain(player, ref, FACT, id, s);
        return change != null ? change : pointer;
    }

    /** Whether a value is one the fact {@code name} takes. */
    static boolean valid(Object value) {
        if (value instanceof String) return !((String) value).isEmpty() && ((String) value).length() <= 64;
        if (!(value instanceof Map) || Obj.map(value).size() != 1) return false;
        Object t = Obj.map(value).get("custom");
        return t instanceof String && ((String) t).trim().length() <= NameEntry.LONGEST;
    }

    /**
     * A player sees a subject for themselves: they learn its current described names, and its given ones too when
     * {@code signed} (a sign says so, or a place's name is shown on entering). Names they knew that are no longer its
     * names they now know to be former ones. Harmless when said again.
     */
    public void seen(String player, SubjectRef ref, Source s, boolean signed) {
        Subject sub = k.store().subject(ref);
        if (sub == null || sub.nameHistory().isEmpty()) return;
        Entry e = k.store().player(player).entry(ref);
        String newest = null;
        for (NameEntry n : sub.nameHistory()) {
            Belief b = e == null ? null : e.belief(KNOWS + n.id);
            boolean knew = b != null && !b.said().isEmpty();
            if (n.current() && (n.source.equals(NameEntry.DESCRIBED) || (signed && n.source.equals(NameEntry.GIVEN)))) {
                k.importPlain(player, ref, KNOWS + n.id, Boolean.TRUE, s);
                newest = n.id;
            } else if (!n.current() && knew && !FORMER.equals(b.value())) {
                k.importPlain(player, ref, KNOWS + n.id, FORMER, s);
            }
        }
        if (newest != null) k.importPlain(player, ref, FACT, newest, s);
    }

    /** One name as a player knows it: the entry, and whether to them it's still the name. */
    public static final class Known {
        public final NameEntry entry;
        public final boolean current;

        Known(NameEntry entry, boolean current) {
            this.entry = entry;
            this.current = current;
        }
    }

    /**
     * The names a player knows, oldest first. To them a name is still current unless they've seen it isn't, or know
     * the name that replaced it.
     */
    public List<Known> known(String player, SubjectRef ref) {
        Subject s = k.store().subject(ref);
        Entry e = k.store().player(player).entry(ref);
        if (s == null || e == null || s.nameHistory().isEmpty()) return Collections.emptyList();
        List<Known> out = new ArrayList<>();
        for (NameEntry n : s.nameHistory()) {
            Belief b = e.belief(KNOWS + n.id);
            if (b == null || b.said().isEmpty()) continue;
            boolean former = FORMER.equals(b.value()) || (n.supersededBy != null && knows(e, n.supersededBy));
            out.add(new Known(n, !former));
        }
        return out;
    }

    private static boolean knows(Entry e, String id) {
        Belief b = e.belief(KNOWS + id);
        return b != null && !b.said().isEmpty();
    }

    /** Whether the player knows this name of the subject, as its name now or a former one. */
    public boolean knowsName(String player, SubjectRef ref, String id) {
        Entry e = k.store().player(player).entry(ref);
        return e != null && knows(e, id);
    }

    /** The player's own name for it, or null. */
    public String custom(String player, SubjectRef ref) {
        Entry e = k.store().player(player).entry(ref);
        Belief b = e == null ? null : e.belief(CUSTOM);
        return b == null || b.said().isEmpty() || !(b.value() instanceof String) ? null : (String) b.value();
    }

    /** The name a player knows it by best: the newest they take to be current, else the newest they know. Null for none. */
    public NameEntry best(String player, SubjectRef ref) {
        NameEntry any = null;
        NameEntry now = null;
        NameEntry named = null;
        for (Known n : known(player, ref)) {
            any = n.entry;
            if (n.current) now = n.entry;
            // A name somebody gave it leads over what it's described as (PLACES-CLUSTER2.md section 2).
            if (n.current && !Places.generic(n.entry)) named = n.entry;
        }
        return named != null ? named : now != null ? now : any;
    }

    /**
     * A player's own name as typed, made fit to show: one line, spaces run together, curly quotes and dashes made plain,
     * and nothing the game's font can't draw (it has Latin to U+00FF and Cyrillic). Null when nothing's left, or it's too long.
     */
    public static String ownName(String typed) {
        if (typed == null) return null;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < typed.length(); i++) {
            char c = typed.charAt(i);
            if (c == '‘' || c == '’') c = '\'';
            else if (c == '“' || c == '”') c = '"';
            else if (c >= '‐' && c <= '—') c = '-';
            if (Character.isWhitespace(c)) {
                if (b.length() > 0 && b.charAt(b.length() - 1) != ' ') b.append(' ');
            } else if ((c >= 0x20 && c < 0x7f) || (c >= 0xa0 && c <= 0xff) || (c >= 0x400 && c <= 0x4ff)) {
                b.append(c);
            }
        }
        String t = b.toString().trim();
        return t.isEmpty() || t.length() > NameEntry.LONGEST ? null : t;
    }

    /** A name in plain words, when it's text; a keyed name's key otherwise (the adapter has the words). */
    public static String plain(Object name) {
        if (name instanceof String) return (String) name;
        return name instanceof Map ? Obj.str(Obj.map(name), "key", "") : "";
    }
}
