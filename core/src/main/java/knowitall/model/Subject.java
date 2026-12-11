package knowitall.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import knowitall.id.SubjectRef;

/**
 * The truth about one thing, per world (MODEL.md §3.1). History is kept: one {@link State} per change, oldest first,
 * the last current. Subjects are never deleted; a vanished one goes {@link SubjectStatus#DORMANT}.
 */
public final class Subject {
    public final SubjectRef ref;
    /** The pack that defines it: {@code hytale} or a mod id. */
    public final String origin;
    private SubjectStatus status;
    private final List<State> states = new ArrayList<>();
    /** Every name it has had (CONTRACT.md §12.7), in the order they came to be known; never shortened. */
    private final List<NameEntry> nameHistory = new ArrayList<>();
    /** Display name key; null means the game's own name. */
    public String names;
    public Display display = Display.JOURNAL;
    /** For sets: {@code none} or {@code members-hidden-until-known}; else null. */
    public String spoiler;
    /** For sets: the set definition as written (CONTRACT.md §6), kept as parsed JSON; else null. */
    public Map<String, Object> set;
    public SubjectRef parent;

    public Subject(SubjectRef ref, String origin, SubjectStatus status, State first) {
        if (ref == null || origin == null || origin.isEmpty() || status == null || first == null) {
            throw new IllegalArgumentException("subject needs a ref, origin, status and a first state");
        }
        this.ref = ref;
        this.origin = origin;
        this.status = status;
        states.add(first);
    }

    public SubjectStatus status() {
        return status;
    }

    public void setStatus(SubjectStatus s) {
        if (s == null) throw new IllegalArgumentException("no status");
        status = s;
    }

    public List<State> states() {
        return Collections.unmodifiableList(states);
    }

    public State current() {
        return states.get(states.size() - 1);
    }

    /** Appends a State; it becomes the current one. */
    public void add(State s) {
        if (s == null) throw new IllegalArgumentException("no state");
        states.add(s);
    }

    /** Every name it has had, oldest first. */
    public List<NameEntry> nameHistory() {
        return Collections.unmodifiableList(nameHistory);
    }

    /** The name entry with this id, or null. */
    public NameEntry nameEntry(String id) {
        for (NameEntry n : nameHistory) {
            if (n.id.equals(id)) return n;
        }
        return null;
    }

    /** Puts a name entry in, in the place of the one with its id, or at the end. Names are never taken out. */
    public void putName(NameEntry n) {
        if (n == null) throw new IllegalArgumentException("no name entry");
        for (int i = 0; i < nameHistory.size(); i++) {
            if (nameHistory.get(i).id.equals(n.id)) {
                nameHistory.set(i, n);
                return;
            }
        }
        nameHistory.add(n);
    }

    /** The current true value of {@code fact}, or null. */
    public Object fact(String fact) {
        return current().facts.get(fact);
    }

    public boolean destroyed() {
        return current().change == Change.DESTROYED;
    }

    // ---- whose fact it is (CONTRACT.md §12.3): a fact's namespace says who may write its true value ----

    /** The mod that owns a fact: {@code Group:Name} of {@code Group:Name/key}; null for the plain ones, the game's and ours. */
    public static String factOwner(String fact) {
        int slash = fact.lastIndexOf('/');
        return slash <= 0 ? null : fact.substring(0, slash);
    }

    /** A writer's facts with every other mod's kept beside them. {@code writer} is a mod, or null for the catalogue. */
    public Map<String, Object> keeping(Map<String, Object> mine, String writer) {
        Map<String, Object> out = new TreeMap<>();
        for (Map.Entry<String, Object> f : current().facts.entrySet()) {
            String owner = factOwner(f.getKey());
            if (owner != null && !owner.equals(writer)) out.put(f.getKey(), f.getValue());
        }
        if (mine != null) out.putAll(mine);
        return out;
    }

    /** The plain facts of a State: what the catalogue said. */
    public static Map<String, Object> plain(Map<String, Object> facts) {
        Map<String, Object> out = new TreeMap<>();
        for (Map.Entry<String, Object> f : facts.entrySet()) {
            if (factOwner(f.getKey()) == null) out.put(f.getKey(), f.getValue());
        }
        return out;
    }

    /** What a mod says is true of a subject that isn't its own: replaces its own facts there, and only those. Whether it changed. */
    public boolean annotate(String mod, Map<String, Object> facts, Time now, String source) {
        if (destroyed()) return false;
        Map<String, Object> next = new TreeMap<>(current().facts);
        next.keySet().removeIf(f -> mod.equals(factOwner(f)));
        if (facts != null) next.putAll(facts);
        if (next.equals(current().facts)) return false;
        add(new State(now, Change.CHANGED, next, source));
        return true;
    }

    /** Whether a mod's facts on this subject came from its sidecar, rather than from its provider. */
    public boolean annotatedBySidecar(String mod) {
        for (int i = states.size() - 1; i >= 0; i--) {
            if (states.get(i).source.equals("sidecar:" + mod)) return true;
            if (states.get(i).source.equals("provider:" + mod)) return false;
        }
        return false;
    }
}
