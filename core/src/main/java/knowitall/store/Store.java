package knowitall.store;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import knowitall.id.SubjectRef;
import knowitall.json.Json;
import knowitall.json.Obj;
import knowitall.model.Counter;
import knowitall.model.Entry;
import knowitall.model.Forgotten;
import knowitall.model.PlayerKnowledge;
import knowitall.model.Subject;

/**
 * KnowItAll's own store, the record of truth (STORAGE-AND-UPDATES.md). One per world, in the world's save folder,
 * keyed by the world's id. Format:
 * <pre>
 *   store.json              header: format, schema, world id, the players it holds
 *   world.json, world.log   subjects (the truth side) and opened containers: a snapshot, then changes since
 *   players/&lt;p&gt;.json, .log  one player's entries, counters and marker toggles, and what operators made them forget:
 *                           a snapshot, then changes since
 * </pre>
 * Every change appends one JSON line ({@code seq}, {@code op}, the whole changed record) to a log. When a log
 * passes {@link #compactAfter} lines, and as many lines as the snapshot has records, the snapshot is rewritten and the
 * log emptied (at shutdown too). Rewriting runs on the game thread, and a world's 8,600 subjects take 25 to 50 ms, so it has to be rare; a snapshot records the last
 * {@code seq} it holds, so a crash between the two replays nothing twice. A torn last line (a crash mid-append) is
 * dropped with a note; any other unreadable line refuses the load. A store from a newer schema is refused; an older
 * one is migrated forward by {@link Migration}s and rewritten whole.
 */
public final class Store {
    public static final String FORMAT = "knowitall.store";
    public static final int SCHEMA = 1;

    /** Thrown when the store can't be opened: a newer schema, another world's store, a damaged file. */
    public static final class StoreException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public StoreException(String message) {
            super(message);
        }
    }

    /** One step forward, from schema {@link #from()} to {@code from() + 1}, applied to each raw record. */
    public interface Migration {
        int from();

        /** {@code type}: {@code subject}, {@code opened}, {@code entry}, {@code counter}, {@code marker}. Returns the record in the next schema. */
        Map<String, Object> record(String type, Map<String, Object> record);
    }

    private final FilePort files;
    private final String world;
    public int compactAfter = 2000;
    private final List<String> notes = new ArrayList<>();
    private final TreeSet<String> players = new TreeSet<>();
    private final Map<SubjectRef, Subject> subjects = new TreeMap<>();
    private final TreeSet<String> opened = new TreeSet<>();
    /** Containers the game filled and nobody has opened: position to {spawner tier or "", drop list}. */
    private final Map<String, String[]> rolled = new TreeMap<>();
    private Loading loading;
    private long version;
    private long worldSeq;
    private int worldLogLines;
    private final Map<String, Loaded> loaded = new TreeMap<>();

    private static final class Loaded {
        final PlayerKnowledge knowledge;
        long seq;
        int logLines;

        Loaded(PlayerKnowledge k) {
            knowledge = k;
        }
    }

    /** Told of each player as they're loaded, before anyone reads them. */
    public interface Loading {
        void loaded(PlayerKnowledge k);
    }

    private Store(FilePort files, String world) {
        this.files = files;
        this.world = world;
    }

    /** Opens (or makes) the store for {@code world}. {@code migrations}: every step ever written, oldest first. */
    public static Store open(FilePort files, String world, List<Migration> migrations) {
        if (world == null || world.isEmpty()) throw new StoreException("no world id");
        Store s = new Store(files, world);
        String head = files.read("store.json");
        if (head == null) {
            s.writeHeader();
            return s;
        }
        Map<String, Object> h;
        try {
            h = Obj.map(Json.parse(head));
        } catch (Json.JsonException e) {
            throw new StoreException("store.json: " + e.getMessage());
        }
        if (h == null || !FORMAT.equals(Obj.str(h, "format"))) throw new StoreException("store.json is not a " + FORMAT + " header");
        int schema = (int) Obj.lng(h, "schema", -1);
        if (schema > SCHEMA) throw new StoreException("store.json has schema " + schema + ", newer than this KnowItAll (" + SCHEMA + "): refusing to load");
        if (schema < 0) throw new StoreException("store.json has no schema");
        if (!world.equals(Obj.str(h, "world"))) throw new StoreException("store.json belongs to world " + Obj.str(h, "world") + ", not " + world);
        for (Object p : Obj.list(h, "players")) {
            if (p instanceof String) s.players.add((String) p);
        }
        List<Migration> steps = new ArrayList<>();
        for (int v = schema; v < SCHEMA; v++) {
            Migration found = null;
            for (Migration m : migrations == null ? Collections.<Migration>emptyList() : migrations) {
                if (m.from() == v) found = m;
            }
            if (found == null) throw new StoreException("no migration from schema " + v);
            steps.add(found);
        }
        s.loadWorld(steps);
        if (!steps.isEmpty()) {
            for (String p : s.players) s.load(p, steps);
            s.compactAll();
            s.writeHeader();
            s.notes.add("migrated from schema " + schema + " to " + SCHEMA);
        }
        return s;
    }

    /** What loading found worth saying (a dropped torn line, a migration). */
    public List<String> notes() {
        return Collections.unmodifiableList(notes);
    }

    public String world() {
        return world;
    }

    private void writeHeader() {
        Map<String, Object> h = Obj.object();
        h.put("format", FORMAT);
        h.put("schema", (long) SCHEMA);
        h.put("world", world);
        h.put("players", new ArrayList<Object>(players));
        files.write("store.json", Json.pretty(h));
    }

    private static Map<String, Object> migrate(List<Migration> steps, String type, Map<String, Object> rec) {
        for (Migration m : steps) rec = m.record(type, rec);
        return rec;
    }

    /** Log lines after {@code seq}, parsed, with a torn last line dropped. */
    private List<Map<String, Object>> logLines(String path, long seq) {
        List<Map<String, Object>> out = new ArrayList<>();
        String text = files.read(path);
        if (text == null) return out;
        List<String> lines = new ArrayList<>();
        int start = 0;
        for (int k = 0; k <= text.length(); k++) {
            if (k == text.length() || text.charAt(k) == '\n') {
                String line = text.substring(start, k).trim();
                if (!line.isEmpty()) lines.add(line);
                start = k + 1;
            }
        }
        for (int k = 0; k < lines.size(); k++) {
            Map<String, Object> m;
            try {
                m = Obj.map(Json.parse(lines.get(k)));
            } catch (Json.JsonException e) {
                m = null;
            }
            if (m == null) {
                if (k == lines.size() - 1 && !text.endsWith("\n")) {
                    notes.add(path + ": dropped a torn last line");
                    break;
                }
                throw new StoreException(path + " line " + (k + 1) + " doesn't read");
            }
            if (Obj.lng(m, "seq", 0) > seq) out.add(m);
        }
        return out;
    }

    private Map<String, Object> readSnapshot(String path) {
        String text = files.read(path);
        if (text == null) return null;
        try {
            return Obj.map(Json.parse(text));
        } catch (Json.JsonException e) {
            throw new StoreException(path + ": " + e.getMessage());
        }
    }

    // ---- the world: subjects and opened containers ----

    private void loadWorld(List<Migration> steps) {
        Map<String, Object> snap = readSnapshot("world.json");
        try {
            if (snap != null) {
                worldSeq = Obj.lng(snap, "seq", 0);
                for (Object o : Obj.list(snap, "subjects")) {
                    Subject sub = Codec.subject(migrate(steps, "subject", Obj.map(o)));
                    subjects.put(sub.ref, sub);
                }
                for (Object o : Obj.list(snap, "opened")) {
                    if (o instanceof String) opened.add((String) o);
                }
                Map<String, Object> r = Obj.map(snap, "rolled");
                if (r != null) {
                    for (String key : r.keySet()) putRolled(key, Obj.list(r, key));
                }
            }
            for (Map<String, Object> line : logLines("world.log", worldSeq)) {
                worldSeq = Math.max(worldSeq, Obj.lng(line, "seq", 0));
                worldLogLines++;
                String op = Obj.str(line, "op", "");
                if (op.equals("subject")) {
                    Subject sub = Codec.subject(migrate(steps, "subject", Obj.map(line, "subject")));
                    subjects.put(sub.ref, sub);
                } else if (op.equals("opened")) {
                    opened.add(Obj.str(line, "key", ""));
                    rolled.remove(Obj.str(line, "key", ""));
                } else if (op.equals("rolled")) {
                    putRolled(Obj.str(line, "key", ""), Obj.list(line, "by"));
                } else {
                    throw new StoreException("world.log: unknown op " + op);
                }
            }
        } catch (Codec.BadRecord e) {
            throw new StoreException("world: " + e.getMessage());
        }
    }

    public Subject subject(SubjectRef ref) {
        return subjects.get(ref);
    }

    /** Goes up whenever a subject is saved: what was worked out from the subjects may be kept until then. */
    public long version() {
        return version;
    }

    /** All subjects, in ref order. */
    public Collection<Subject> subjects() {
        return Collections.unmodifiableCollection(subjects.values());
    }

    /** Records a new or changed subject. Call after every change to it. */
    public void saveSubject(Subject s) {
        subjects.put(s.ref, s);
        version++;
        Map<String, Object> line = Obj.object();
        line.put("seq", ++worldSeq);
        line.put("op", "subject");
        line.put("subject", Codec.subject(s));
        appendWorld(line);
    }

    /**
     * A container opened for the first time anywhere in this world? (One trial per chest, by position, across all
     * players: MODEL.md §3.4.) {@code key} is the adapter's (world and position). Records it and returns true the
     * first time, false after.
     */
    public boolean markOpened(String key) {
        if (!opened.add(key)) return false;
        rolled.remove(key);
        Map<String, Object> line = Obj.object();
        line.put("seq", ++worldSeq);
        line.put("op", "opened");
        line.put("key", key);
        appendWorld(line);
        return true;
    }

    private void putRolled(String key, List<Object> by) {
        if (by != null && by.size() == 2) rolled.put(key, new String[] {String.valueOf(by.get(0)), String.valueOf(by.get(1))});
    }

    /**
     * The game filled a container: by which block spawner's tier (null when none placed it) and from which drop list.
     * The game forgets both, so they're kept until somebody opens it.
     */
    public void saveRolled(String key, String tier, String list) {
        if (opened.contains(key) || list == null) return;
        String t = tier == null ? "" : tier;
        String[] had = rolled.get(key);
        if (had != null && had[0].equals(t) && had[1].equals(list)) return;
        rolled.put(key, new String[] {t, list});
        Map<String, Object> line = Obj.object();
        line.put("seq", ++worldSeq);
        line.put("op", "rolled");
        line.put("key", key);
        line.put("by", pair(t, list));
        appendWorld(line);
    }

    private static List<Object> pair(String a, String b) {
        List<Object> l = new ArrayList<>();
        l.add(a);
        l.add(b);
        return l;
    }

    /** {tier or "", list} of a container nobody has opened, or null when its filling wasn't seen. */
    public String[] rolled(String key) {
        String[] r = rolled.get(key);
        return r == null ? null : r.clone();
    }

    /**
     * Forgets the containers whose key starts with this: those of a copy of a world that's gone for good. The files lose
     * them at the next compaction, shutdown's at the latest; until then they only take room.
     */
    public int forgetContainers(String prefix) {
        int n = opened.size() + rolled.size();
        opened.removeIf(k -> k.startsWith(prefix));
        rolled.keySet().removeIf(k -> k.startsWith(prefix));
        return n - opened.size() - rolled.size();
    }

    private void appendWorld(Map<String, Object> line) {
        files.append("world.log", Json.write(line) + "\n");
        if (++worldLogLines >= Math.max(compactAfter, subjects.size() + opened.size() + rolled.size())) compactWorld();
    }

    private void compactWorld() {
        Map<String, Object> snap = Obj.object();
        snap.put("schema", (long) SCHEMA);
        snap.put("seq", worldSeq);
        List<Object> subs = new ArrayList<>();
        for (Subject s : subjects.values()) subs.add(Codec.subject(s));
        snap.put("subjects", subs);
        snap.put("opened", new ArrayList<Object>(opened));
        if (!rolled.isEmpty()) {
            Map<String, Object> r = Obj.object();
            for (Map.Entry<String, String[]> e : rolled.entrySet()) r.put(e.getKey(), pair(e.getValue()[0], e.getValue()[1]));
            snap.put("rolled", r);
        }
        files.write("world.json", Json.write(snap) + "\n");
        files.write("world.log", "");
        worldLogLines = 0;
    }

    // ---- players ----

    /** A file name for a player id: letters, digits, '-', '_' and '.' kept, anything else as ~hex. */
    static String fileName(String player) {
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < player.length(); k++) {
            char c = player.charAt(k);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-' || c == '_' || (c == '.' && k > 0)) {
                b.append(c);
            } else {
                String h = Integer.toHexString(c);
                b.append('~');
                for (int p = h.length(); p < 4; p++) b.append('0');
                b.append(h);
            }
        }
        return "players/" + b;
    }

    /** The player's knowledge, loaded on first use (made empty for a new player). */
    public PlayerKnowledge player(String player) {
        Loaded l = loaded.get(player);
        if (l == null) l = load(player, Collections.<Migration>emptyList());
        return l.knowledge;
    }

    /** Players this store holds, in id order. */
    public List<String> players() {
        return new ArrayList<>(players);
    }

    public void onLoad(Loading l) {
        loading = l;
        for (Loaded x : new ArrayList<>(loaded.values())) l.loaded(x.knowledge);
    }

    private Loaded load(String player, List<Migration> steps) {
        if (player == null || player.isEmpty()) throw new StoreException("no player id");
        Loaded l = new Loaded(new PlayerKnowledge(player));
        String base = fileName(player);
        try {
            Map<String, Object> snap = readSnapshot(base + ".json");
            if (snap != null) {
                if (!player.equals(Obj.str(snap, "player"))) throw new StoreException(base + ".json belongs to " + Obj.str(snap, "player"));
                l.seq = Obj.lng(snap, "seq", 0);
                for (Object o : Obj.list(snap, "entries")) l.knowledge.put(Codec.entry(player, migrate(steps, "entry", Obj.map(o))));
                for (Object o : Obj.list(snap, "counters")) l.knowledge.put(Codec.counter(migrate(steps, "counter", Obj.map(o))));
                Map<String, Object> markers = Obj.map(snap, "markers");
                if (markers != null) {
                    for (String k : markers.keySet()) l.knowledge.marker(k, Obj.bool(markers, k, false));
                }
                for (Object o : Obj.list(snap, "forgotten")) l.knowledge.putForgotten(Codec.forgotten(Obj.map(o)));
                for (Object o : Obj.list(snap, "unlearned")) l.knowledge.forget(Codec.ref(o, "unlearned subject"));
            }
            for (Map<String, Object> line : logLines(base + ".log", l.seq)) {
                l.seq = Math.max(l.seq, Obj.lng(line, "seq", 0));
                l.logLines++;
                String op = Obj.str(line, "op", "");
                if (op.equals("entry")) {
                    l.knowledge.put(Codec.entry(player, migrate(steps, "entry", Obj.map(line, "entry"))));
                } else if (op.equals("counter")) {
                    l.knowledge.put(Codec.counter(migrate(steps, "counter", Obj.map(line, "counter"))));
                } else if (op.equals("marker")) {
                    l.knowledge.marker(Obj.str(line, "key", ""), line.get("shown") == null ? null : Obj.bool(line, "shown", false));
                } else if (op.equals("forget")) {
                    List<SubjectRef> entries = new ArrayList<>();
                    for (Object o : Obj.list(line, "subjects")) entries.add(Codec.ref(o, "forgotten subject"));
                    forget(l.knowledge, Codec.forgotten(Obj.map(line, "forgotten")), entries, texts(line, "keys"), texts(line, "markers"));
                } else {
                    throw new StoreException(base + ".log: unknown op " + op);
                }
            }
        } catch (Codec.BadRecord e) {
            throw new StoreException(base + ": " + e.getMessage());
        }
        loaded.put(player, l);
        if (players.add(player)) writeHeader();
        if (loading != null) loading.loaded(l.knowledge);
        return l;
    }

    /** Records a new or changed entry. Call after every change to it. */
    public void saveEntry(Entry e) {
        Loaded l = loadedFor(e.player);
        l.knowledge.put(e);
        Map<String, Object> line = Obj.object();
        line.put("seq", ++l.seq);
        line.put("op", "entry");
        line.put("entry", Codec.entry(e));
        appendPlayer(l, line);
    }

    /** Records a new or changed counter. */
    public void saveCounter(String player, Counter c) {
        Loaded l = loadedFor(player);
        l.knowledge.put(c);
        Map<String, Object> line = Obj.object();
        line.put("seq", ++l.seq);
        line.put("op", "counter");
        line.put("counter", Codec.counter(c));
        appendPlayer(l, line);
    }

    /** Records a map-marker toggle; null forgets it. */
    public void saveMarker(String player, String key, Boolean shown) {
        Loaded l = loadedFor(player);
        l.knowledge.marker(key, shown);
        Map<String, Object> line = Obj.object();
        line.put("seq", ++l.seq);
        line.put("op", "marker");
        line.put("key", key);
        if (shown != null) line.put("shown", shown);
        appendPlayer(l, line);
    }

    /**
     * An operator made the player forget: takes the entries, counters and marker switches away, and keeps a record of it
     * for good (CONTRACT.md §12.6). Nothing else here ever deletes.
     */
    public void forget(String player, Forgotten record, List<SubjectRef> entries, List<String> counters, List<String> markers) {
        Loaded l = loadedFor(player);
        forget(l.knowledge, record, entries, counters, markers);
        Map<String, Object> line = Obj.object();
        line.put("seq", ++l.seq);
        line.put("op", "forget");
        line.put("forgotten", Codec.forgotten(record));
        line.put("subjects", refs(entries));
        line.put("keys", new ArrayList<Object>(counters));
        line.put("markers", new ArrayList<Object>(markers));
        appendPlayer(l, line);
    }

    private static void forget(PlayerKnowledge k, Forgotten record, List<SubjectRef> entries, List<String> counters, List<String> markers) {
        for (SubjectRef r : entries) k.forget(r);
        for (String key : counters) k.forgetCounter(key);
        for (String key : markers) k.marker(key, null);
        k.putForgotten(record);
    }

    private static List<Object> refs(Collection<SubjectRef> refs) {
        List<Object> out = new ArrayList<>();
        for (SubjectRef r : refs) out.add(r.text());
        return out;
    }

    private static List<String> texts(Map<String, Object> m, String key) {
        List<String> out = new ArrayList<>();
        for (Object o : Obj.list(m, key)) out.add(String.valueOf(o));
        return out;
    }

    private Loaded loadedFor(String player) {
        player(player);
        return loaded.get(player);
    }

    private void appendPlayer(Loaded l, Map<String, Object> line) {
        files.append(fileName(l.knowledge.player) + ".log", Json.write(line) + "\n");
        if (++l.logLines >= Math.max(compactAfter, l.knowledge.entries().size() + l.knowledge.counters().size())) compactPlayer(l);
    }

    private void compactPlayer(Loaded l) {
        PlayerKnowledge k = l.knowledge;
        Map<String, Object> snap = Obj.object();
        snap.put("schema", (long) SCHEMA);
        snap.put("player", k.player);
        snap.put("seq", l.seq);
        List<Object> entries = new ArrayList<>();
        for (Entry e : k.entries().values()) entries.add(Codec.entry(e));
        snap.put("entries", entries);
        List<Object> counters = new ArrayList<>();
        for (Counter c : k.counters().values()) counters.add(Codec.counter(c));
        snap.put("counters", counters);
        snap.put("markers", new TreeMap<String, Object>(k.markers()));
        if (!k.forgotten().isEmpty()) {
            List<Object> forgotten = new ArrayList<>();
            for (Forgotten f : k.forgotten()) forgotten.add(Codec.forgotten(f));
            snap.put("forgotten", forgotten);
            snap.put("unlearned", refs(k.unlearned()));
        }
        String base = fileName(k.player);
        files.write(base + ".json", Json.write(snap) + "\n");
        files.write(base + ".log", "");
        l.logLines = 0;
    }

    /** Rewrites every loaded snapshot and empties the logs (at shutdown, after a migration). */
    public void compactAll() {
        compactWorld();
        for (Loaded l : loaded.values()) compactPlayer(l);
    }

    /** Forgets a player's loaded knowledge after compacting it (a player who left); it reloads on next use. */
    public void unload(String player) {
        Loaded l = loaded.remove(player);
        if (l != null && l.logLines > 0) compactPlayer(l);
    }
}
