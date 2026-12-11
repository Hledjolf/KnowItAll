package knowitall.notes;

import hledjolf.knowitall.api.Listener;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import knowitall.engine.Knowledge;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.model.Belief;
import knowitall.model.Display;
import knowitall.model.Entry;
import knowitall.model.Identity;

/**
 * Small notices at the side of the screen (FIELD-NOTES-UI.md, "Small surfaces"): new entries, a collection that revealed
 * itself, a ??? that turned out to be something. Game-neutral: the adapter asks for what there is to show every couple of
 * seconds and shows it.
 * <p>A player learns a dozen things from one tree, so new entries are gathered up: one notice names a few and counts the
 * rest, and the next waits a while. What the player may not see is never in one, and neither is what the game itself
 * announces (its regions) or what has a banner of its own (a completed collection, {@code Recognition}). On by default; off
 * for the whole world by an operator, or by each player for themselves.
 */
public final class Toasts implements Listener {
    /** The player's own switch, kept with their marker switches: false when they've turned notices off. */
    static final String SWITCH = "pref:toasts";
    /** Between two notices of new entries. */
    static final long GAP = 8000;
    /** What one deed teaches comes in one after another: wait until it's all there. */
    static final long SETTLE = 700;
    static final int NAMED = 3;
    /** More new entries than this between two notices aren't told apart any more. */
    static final int MOST = 200;

    public static final class Toast {
        public final String title;
        public final String text;
        /** Whose icon to show, or null: never a ???'s. */
        public final SubjectRef icon;

        Toast(String title, String text, SubjectRef icon) {
            this.title = title;
            this.text = text;
            this.icon = icon;
        }
    }

    private static final class Waiting {
        final Set<SubjectRef> fresh = new LinkedHashSet<>();
        final Set<SubjectRef> identified = new LinkedHashSet<>();
        final Set<SubjectRef> revealed = new LinkedHashSet<>();
        long last;
        long shown;

        boolean empty() {
            return fresh.isEmpty() && identified.isEmpty() && revealed.isEmpty();
        }

        void clear() {
            fresh.clear();
            identified.clear();
            revealed.clear();
        }
    }

    private final Knowledge k;
    private final FieldNotes notes;
    private final Map<String, Waiting> waiting = new TreeMap<>();
    /** The operator setting {@code Knowledge.Toasts}. */
    public boolean on = true;
    /** {@code Notices.SecondsBetween}, in milliseconds. */
    public long gap = GAP;

    Toasts(Knowledge k, FieldNotes notes) {
        this.k = k;
        this.notes = notes;
        k.registerListener(Knowledge.SELF, this);
    }

    public boolean wantedBy(String player) {
        return !Boolean.FALSE.equals(k.store().player(player).markers().get(SWITCH));
    }

    void wanted(String player, boolean on) {
        k.store().saveMarker(player, SWITCH, on ? null : Boolean.FALSE);
    }

    // ------------------------------------------------------------------ what happened

    @Override
    public void knowledgeChanged(String player, String subject, String fact, String change, String display) {
        boolean known = "identified".equals(change);
        if (!known && !"learned".equals(change)) return;
        SubjectRef ref = SubjectRef.parse(subject);
        Entry e = entry(player, ref);
        if (e == null) return;
        if (known) add(player, ref, waiting(player).identified);
        else if (first(e)) add(player, ref, waiting(player).fresh);
    }

    @Override
    public void unknownCreated(String player, String subject, String hintKey) {
        SubjectRef ref = SubjectRef.parse(subject);
        // Without a hint it's one of a collection's ??? rows: the collection says so.
        if (hintKey != null && entry(player, ref) != null) add(player, ref, waiting(player).fresh);
    }

    @Override
    public void collectionRevealed(String player, String set, boolean totalRevealed) {
        SubjectRef ref = SubjectRef.parse(set);
        if (totalRevealed || ref == null || notes.revealedParent(player, ref) != null) return; // a verse of a song that shows itself
        if (entry(player, ref) != null) add(player, ref, waiting(player).revealed);
    }

    /** The game has told the player of this one itself (a creature's memory): no notice of ours. */
    public void announced(String player, SubjectRef ref) {
        waiting(player).fresh.remove(ref);
    }

    private void add(String player, SubjectRef ref, Set<SubjectRef> to) {
        if (to.size() < MOST) to.add(ref);
        waiting(player).last = k.now().wall;
    }

    private Waiting waiting(String player) {
        Waiting w = waiting.get(player);
        if (w == null) {
            w = new Waiting();
            waiting.put(player, w);
        }
        return w;
    }

    /** The entry, if it's one to tell of: on a tab the player can see, and not the game's own to announce. */
    private Entry entry(String player, SubjectRef ref) {
        Entry e = ref == null ? null : k.store().player(player).entry(ref);
        if (e == null || e.display != Display.JOURNAL || FieldNotes.tab(e) == null) return null;
        return ref.kind() == Kind.PLACE && ref.owner() == null ? null : e;
    }

    /** Whether this is the first thing the player knows of it. */
    private static boolean first(Entry e) {
        if (e.beliefs().size() != 1) return false;
        Belief b = e.beliefs().values().iterator().next();
        return b.said().size() == 1 && b.more() == 0;
    }

    // ------------------------------------------------------------------ what to show

    /** What to show a player now; each thing once. Ask every second or two. */
    public List<Toast> take(String player, FieldNotes.Names names) {
        Waiting w = waiting.get(player);
        if (w == null || w.empty()) return Collections.emptyList();
        if (!on || !wantedBy(player)) {
            w.clear();
            return Collections.emptyList();
        }
        long now = k.now().wall;
        if (now - w.last < SETTLE && now >= w.last) return Collections.emptyList();
        List<Toast> out = new ArrayList<>();
        w.fresh.removeAll(w.identified);
        w.fresh.removeAll(w.revealed);
        add(out, "New collection", w.revealed, player, names);
        add(out, "So that's what it was", w.identified, player, names);
        if (w.shown == 0 || now - w.shown >= gap || now < w.shown) {
            int before = out.size();
            add(out, "New in your Field Notes", w.fresh, player, names);
            if (out.size() > before) w.shown = now;
        }
        return out;
    }

    private void add(List<Toast> out, String title, Set<SubjectRef> of, String player, FieldNotes.Names names) {
        Set<String> all = new LinkedHashSet<>();
        SubjectRef icon = null;
        for (SubjectRef ref : of) {
            Entry e = entry(player, ref);
            if (e == null) continue; // forgotten since
            all.add(notes.rowName(e, names)); // a block and its item go by one name
            if (icon == null && e.identity == Identity.KNOWN) icon = ref; // a ???'s would give it away
        }
        of.clear();
        if (all.isEmpty()) return;
        List<String> named = new ArrayList<>(all);
        int more = named.size() - NAMED;
        if (more == 1) more = 0; // "and 1 more" is no shorter than its name
        if (more > 0) named = named.subList(0, NAMED);
        out.add(new Toast(title, FieldNotes.join(named) + (more > 0 ? " and " + more + " more" : ""), icon));
    }
}
