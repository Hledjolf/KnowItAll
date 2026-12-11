package knowitall.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import knowitall.id.SubjectRef;

/** Everything one player knows: entries by subject, counters by key, map-marker toggles (MODEL.md §3.3–§3.5). */
public final class PlayerKnowledge {
    public final String player;
    private final Map<SubjectRef, Entry> entries = new TreeMap<>();
    private final Map<String, Counter> counters = new TreeMap<>();
    /** Marker toggles (FIELD-NOTES-UI.md): a subject or group key → shown. */
    private final Map<String, Boolean> markers = new TreeMap<>();
    private final List<Forgotten> forgotten = new ArrayList<>();
    /** What an operator made them forget and they haven't learned of since: the game remembers it, and mustn't give it back. */
    private final Set<SubjectRef> unlearned = new TreeSet<>();

    public PlayerKnowledge(String player) {
        this.player = player;
    }

    public Map<SubjectRef, Entry> entries() {
        return Collections.unmodifiableMap(entries);
    }

    public Entry entry(SubjectRef s) {
        return entries.get(s);
    }

    public void put(Entry e) {
        if (!e.player.equals(player)) throw new IllegalArgumentException("entry for " + e.player + " put into " + player);
        entries.put(e.subject, e);
        unlearned.remove(e.subject);
    }

    public Map<String, Counter> counters() {
        return Collections.unmodifiableMap(counters);
    }

    public Counter counter(String key) {
        return counters.get(key);
    }

    public void put(Counter c) {
        counters.put(c.key(), c);
    }

    /** What operators made them forget, oldest first. */
    public List<Forgotten> forgotten() {
        return Collections.unmodifiableList(forgotten);
    }

    /** Subjects they were made to forget and haven't learned of since. */
    public Set<SubjectRef> unlearned() {
        return Collections.unmodifiableSet(unlearned);
    }

    /** For the store: takes an entry away for good. */
    public void forget(SubjectRef s) {
        entries.remove(s);
        unlearned.add(s);
    }

    /** For the store: takes a counter away for good. */
    public void forgetCounter(String key) {
        counters.remove(key);
    }

    /** For the store. */
    public void putForgotten(Forgotten f) {
        forgotten.add(f);
    }

    public Map<String, Boolean> markers() {
        return Collections.unmodifiableMap(markers);
    }

    /** A marker's switch; null forgets it, so that the entry follows its groups. */
    public void marker(String key, Boolean shown) {
        if (shown == null) markers.remove(key);
        else markers.put(key, shown);
    }
}
