package knowitall.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import knowitall.id.SubjectRef;
import knowitall.json.Obj;

/**
 * One name a subject has had (CONTRACT.md §12.7): kept with the subject, never deleted. A name is current while it has
 * no {@code until} and nothing superseded it. Immutable: a change is a new entry in the same place.
 */
public final class NameEntry {
    /** How it came to be called that: from how it looks, given by somebody, or a player's own (never truth). */
    public static final String DESCRIBED = "described";
    public static final String GIVEN = "given";
    public static final String CUSTOM = "custom";
    static final Set<String> SOURCES = new HashSet<>(Arrays.asList(DESCRIBED, GIVEN, CUSTOM));
    /** Why a name stopped being its name, in words of its own; anything else is a language key. */
    public static final Set<String> WHYS = new HashSet<>(Arrays.asList("renamed", "ruined", "conquered", "restored", "founded"));
    /** The longest name taken, in letters. */
    public static final int LONGEST = 100;

    public final String id;
    /** Text, or a language key with arguments: {@code {"key": ..., "args": {...}}}. */
    public final Object name;
    public final String source;
    /** The mod that wrote it (a player's id for {@code custom}). */
    public final String by;
    /** Game time, as the writer counts it; null when it didn't say. */
    public final Long from;
    public final Long until;
    public final String supersededBy;
    public final String why;
    /** Subjects the name depends on, as references. */
    public final List<String> refersTo;

    public NameEntry(String id, Object name, String source, String by, Long from, Long until, String supersededBy, String why, List<String> refersTo) {
        this.id = id;
        this.name = name;
        this.source = source;
        this.by = by;
        this.from = from;
        this.until = until;
        this.supersededBy = supersededBy;
        this.why = why;
        this.refersTo = refersTo == null ? Collections.<String>emptyList() : Collections.unmodifiableList(new ArrayList<>(refersTo));
    }

    public boolean current() {
        return until == null && supersededBy == null;
    }

    /** The same name, ended: from {@code at}, replaced by {@code by} (or null), for {@code why}. */
    public NameEntry ended(Long at, String by, String why) {
        return new NameEntry(id, name, source, this.by, from, until != null ? until : at, supersededBy != null ? supersededBy : by,
            this.why != null ? this.why : why, refersTo);
    }

    /** As the contract writes it. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new TreeMap<>();
        m.put("id", id);
        m.put("name", name instanceof Map ? new TreeMap<>(Obj.map(name)) : name);
        m.put("source", source);
        m.put("by", by);
        if (from != null) m.put("from", from);
        if (until != null) m.put("until", until);
        if (supersededBy != null) m.put("supersededBy", supersededBy);
        if (why != null) m.put("why", why);
        if (!refersTo.isEmpty()) m.put("refersTo", new ArrayList<Object>(refersTo));
        return m;
    }

    /**
     * An entry as a writer gave it, or as the store kept it. {@code by} is who's writing, when the entry doesn't say (and
     * it must agree when it does); null takes the entry's own. Throws {@link IllegalArgumentException} saying what's wrong.
     */
    public static NameEntry of(Map<String, Object> m, String by) {
        if (m == null) throw new IllegalArgumentException("a name entry is an object");
        String id = Obj.str(m, "id");
        if (id == null || id.isEmpty() || id.length() > 64 || !plainId(id)) throw new IllegalArgumentException("a name entry needs an id of letters, digits, - _ . or #: " + id);
        Object name = m.get("name");
        if (name instanceof String) {
            String t = ((String) name).trim();
            if (t.isEmpty() || t.length() > LONGEST) throw new IllegalArgumentException(id + ": a name is 1 to " + LONGEST + " letters");
            name = t;
        } else if (name instanceof Map) {
            Map<String, Object> n = Obj.map(name);
            String key = Obj.str(n, "key");
            if (key == null || key.isEmpty()) throw new IllegalArgumentException(id + ": a keyed name needs a key");
            Map<String, Object> args = new TreeMap<>();
            Map<String, Object> given = Obj.map(n, "args");
            if (n.get("args") != null && given == null) throw new IllegalArgumentException(id + ": args is an object");
            if (given != null) {
                for (Map.Entry<String, Object> a : given.entrySet()) {
                    if (!(a.getValue() instanceof String) && !(a.getValue() instanceof Number) && !(a.getValue() instanceof Boolean)) {
                        throw new IllegalArgumentException(id + ": arg " + a.getKey() + " is a text or a number");
                    }
                    args.put(a.getKey(), a.getValue());
                }
            }
            Map<String, Object> keyed = new TreeMap<>();
            keyed.put("key", key);
            if (!args.isEmpty()) keyed.put("args", args);
            name = keyed;
        } else {
            throw new IllegalArgumentException(id + ": a name is a text or {key, args}");
        }
        String source = Obj.str(m, "source");
        if (source == null || !SOURCES.contains(source)) throw new IllegalArgumentException(id + ": source is described, given or custom, not " + source);
        String said = Obj.str(m, "by");
        if (by != null && said != null && !said.equals(by)) throw new IllegalArgumentException(id + ": by " + said + ", but " + by + " is writing it");
        String who = by != null ? by : said;
        if (who == null || who.isEmpty()) throw new IllegalArgumentException(id + ": no by");
        List<String> refers = new ArrayList<>();
        Object r = m.get("refersTo");
        if (r instanceof String) r = Collections.singletonList(r);
        if (r != null && !(r instanceof List)) throw new IllegalArgumentException(id + ": refersTo is a list of subjects");
        if (r != null) {
            for (Object x : (List<?>) r) {
                SubjectRef ref = x instanceof String ? SubjectRef.parse((String) x) : null;
                if (ref == null) throw new IllegalArgumentException(id + ": refersTo " + x + " isn't a subject reference");
                if (!refers.contains(ref.text())) refers.add(ref.text());
            }
        }
        String sup = Obj.str(m, "supersededBy");
        String why = Obj.str(m, "why");
        if (sup != null && sup.equals(id)) throw new IllegalArgumentException(id + ": superseded by itself");
        return new NameEntry(id, name, source, who, time(m, "from", id), time(m, "until", id), sup == null || sup.isEmpty() ? null : sup,
            why == null || why.isEmpty() ? null : why, refers);
    }

    private static Long time(Map<String, Object> m, String key, String id) {
        Object v = m.get(key);
        if (v == null) return null;
        if (!(v instanceof Number)) throw new IllegalArgumentException(id + ": " + key + " is a number");
        return ((Number) v).longValue();
    }

    /** An id fit to be part of a fact key: {@code name:<id>}. */
    static boolean plainId(String id) {
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '-' && c != '_' && c != '.' && c != '#') return false;
        }
        return true;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof NameEntry && ((NameEntry) o).toMap().equals(toMap());
    }

    @Override
    public int hashCode() {
        return toMap().hashCode();
    }

    @Override
    public String toString() {
        return toMap().toString();
    }
}
