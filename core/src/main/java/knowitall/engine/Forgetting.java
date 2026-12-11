package knowitall.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.model.Belief;
import knowitall.model.Counter;
import knowitall.model.Entry;
import knowitall.model.Forgotten;
import knowitall.model.Identity;
import knowitall.model.PlayerKnowledge;
import knowitall.model.Source;
import knowitall.model.Subject;
import knowitall.notes.Markers;
import knowitall.sidecar.Sidecars;

/**
 * {@code /fieldnotes op forget} (CONTRACT.md §12.6): makes one player's notes as if some things had never happened. What
 * goes, for each thing forgotten:
 * <ul>
 * <li>its entry, its counts and its map marker, and what they just did to it;</li>
 * <li>what other entries and counts say of it: that it gave an item, that it dropped from something, that a creature is
 * one of its people;</li>
 * <li>what it taught, if it was a book or a collection: only what nobody else told them;</li>
 * <li>the mark of completing a collection it was needed for.</li>
 * </ul>
 * What's true stays, and so does what other players know. Who did it, and when, is kept with the player's notes.
 */
final class Forgetting {
    private final Knowledge k;
    private final String player;
    private final PlayerKnowledge notes;
    private final Predicate<SubjectRef> gone;

    private Forgetting(Knowledge k, String player, Predicate<SubjectRef> gone) {
        this.k = k;
        this.player = player;
        this.notes = k.store().player(player);
        this.gone = gone;
    }

    /** Everything. */
    static Forgotten all(Knowledge k, String player, String by) {
        return new Forgetting(k, player, r -> true).run("all", by);
    }

    static Forgotten kind(Knowledge k, String player, Kind kind, String by) {
        return new Forgetting(k, player, r -> r.kind() == kind).run("kind:" + kind.text(), by);
    }

    /** One subject; a set goes with everything in it, at any depth. */
    static Forgotten subject(Knowledge k, String player, SubjectRef ref, String by) {
        Set<SubjectRef> in = new TreeSet<>();
        k.addDeep(ref, in, 0);
        return new Forgetting(k, player, in::contains).run(ref.text(), by);
    }

    private Forgotten run(String what, String by) {
        Set<SubjectRef> entries = new TreeSet<>();
        List<Entry> changed = new ArrayList<>();
        for (Entry e : new ArrayList<>(notes.entries().values())) {
            if (gone.test(e.subject) || madeBy(e)) entries.add(e.subject);
            else if (strip(e)) {
                if (nothingLeft(e)) entries.add(e.subject);
                else changed.add(e);
            }
        }
        Set<SubjectRef> less = new TreeSet<>(entries);
        for (Entry e : changed) less.add(e.subject);
        for (Entry set : completedWith(less, entries)) {
            if (k.isCompleteWithout(player, k.store().subject(set.subject), entries)) continue;
            set.removeBelief(Sidecars.COMPLETED);
            if (nothingLeft(set)) entries.add(set.subject);
            else if (!changed.contains(set)) changed.add(set);
        }
        changed.removeIf(e -> entries.contains(e.subject));

        List<String> counters = new ArrayList<>();
        List<Counter> recounted = new ArrayList<>();
        for (Counter c : new ArrayList<>(notes.counters().values())) {
            if (gone.test(c.subject)) {
                counters.add(c.key());
                continue;
            }
            boolean had = !c.empty();
            if (!c.forget(i -> goneId(i), this::from)) continue;
            if (had && c.empty()) counters.add(c.key()); // tries that gave nothing the player remembers
            else recounted.add(c);
        }

        Forgotten record = new Forgotten(k.now(), by, what, entries.size(), counters.size() + recounted.size());
        List<Entry> before = new ArrayList<>();
        for (SubjectRef r : entries) before.add(notes.entry(r));
        k.store().forget(player, record, new ArrayList<>(entries), counters, markers(entries));
        for (Entry e : changed) k.store().saveEntry(e);
        for (Counter c : recounted) k.store().saveCounter(player, c);
        k.forgot(player, gone, entries);
        for (Entry e : before) k.tellForgotten(player, e.subject, e.display);
        for (Entry e : changed) k.tellForgotten(player, e.subject, e.display);
        return record;
    }

    private boolean goneId(String item) {
        SubjectRef r = SubjectRef.parse("item:" + item);
        return r != null && gone.test(r);
    }

    /** Whether this is something a forgotten book or collection said. */
    private boolean from(Source s) {
        SubjectRef r = s == null || s.id == null ? null : SubjectRef.parse(s.id);
        return r != null && gone.test(r);
    }

    /** A ??? that a forgotten book made. */
    private boolean madeBy(Entry e) {
        return e.identity == Identity.UNIDENTIFIED && from(e.hintSource);
    }

    /** Takes out what an entry says of the forgotten, and what the forgotten said of it. Returns whether anything went. */
    private boolean strip(Entry e) {
        boolean any = false;
        for (Map.Entry<String, Belief> b : new ArrayList<>(e.beliefs().entrySet())) {
            boolean names = gives(b.getKey()) || (b.getValue().value() instanceof String && named((String) b.getValue().value()));
            if (!names && !b.getValue().forget(this::from)) continue;
            if (names || b.getValue().said().isEmpty()) e.removeBelief(b.getKey());
            any = true;
        }
        return any;
    }

    /** {@code source:<from>|<action>}: that the forgotten gives this item. */
    private boolean gives(String fact) {
        int bar = fact.lastIndexOf('|');
        return fact.startsWith(Knowledge.SOURCE_FACT) && bar > 0 && named(fact.substring(Knowledge.SOURCE_FACT.length(), bar));
    }

    private boolean named(String text) {
        SubjectRef r = text.indexOf(':') > 0 ? SubjectRef.parse(text) : null;
        return r != null && gone.test(r);
    }

    private static boolean nothingLeft(Entry e) {
        return e.beliefs().isEmpty() && e.tags().isEmpty() && e.identity == Identity.KNOWN;
    }

    /** The collections marked complete that something less known now counts towards, at any depth, and that aren't going themselves. */
    private List<Entry> completedWith(Set<SubjectRef> less, Set<SubjectRef> entries) {
        List<Entry> out = new ArrayList<>();
        Set<SubjectRef> seen = new TreeSet<>();
        List<SubjectRef> todo = new ArrayList<>(less);
        for (int i = 0; i < todo.size(); i++) {
            for (Subject set : k.holders(todo.get(i))) {
                if (!seen.add(set.ref)) continue;
                todo.add(set.ref);
                Entry e = entries.contains(set.ref) ? null : notes.entry(set.ref);
                if (e != null && e.belief(Sidecars.COMPLETED) != null) out.add(e);
            }
        }
        return out;
    }

    /** The marker switches that go: the forgotten things' own, and those of the player's groups with nothing left in them. */
    private List<String> markers(Set<SubjectRef> entries) {
        Set<String> groups = new TreeSet<>();
        for (Entry e : notes.entries().values()) {
            if (entries.contains(e.subject)) continue;
            for (Entry.Tag t : e.tags()) groups.add(t.tag);
        }
        List<String> out = new ArrayList<>();
        for (String key : notes.markers().keySet()) {
            if (key.startsWith(Markers.GROUP) ? !groups.contains(key) : named(key)) out.add(key);
        }
        return out;
    }
}
