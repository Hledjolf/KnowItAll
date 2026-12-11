package knowitall.notes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import knowitall.engine.Knowledge;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.json.Obj;
import knowitall.model.Belief;
import knowitall.model.Display;
import knowitall.model.Entry;
import knowitall.model.Identity;
import knowitall.model.Subject;

/**
 * Which of the places a player knows are marked on their map (FIELD-NOTES-UI.md, decision 3), game-neutral. Anything in
 * their notes with a believed position ({@code located}) can be marked, one by one or in groups; nothing is until they
 * ask. A group is:
 * <ul>
 * <li>a region: what lies in it ({@code place:...});</li>
 * <li>a collection they've revealed: its members ({@code set:...});</li>
 * <li>a people: what they believe is that people's ({@code people:...});</li>
 * <li>one of their own ({@code group:<name>}), kept as a tag on each entry.</li>
 * </ul>
 * A group that's shown shows what joins it later too. An entry's own switch beats its groups'.
 */
public final class Markers {
    /** Most markers on one player's map. */
    public static final int MAX_DRAWN = 500;
    /** Keys and tags of the player's own groups start with this. */
    public static final String GROUP = "group:";
    static final int NAME_LENGTH = 32;

    /** A marker to draw: the subject, what its label says, and where. */
    public static final class Drawn {
        public final SubjectRef subject;
        public final String label;
        /** The player doesn't know what's there: a ??? with a position. */
        public final boolean unknown;
        public final double x;
        public final double y;
        public final double z;

        Drawn(SubjectRef subject, String label, boolean unknown, double x, double y, double z) {
            this.subject = subject;
            this.label = label;
            this.unknown = unknown;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    /** How many of a group's entries have a position, and how many of those are shown. */
    static final class Tally {
        int located;
        int shown;

        boolean all() {
            return located > 0 && shown == located;
        }
    }

    private final Knowledge k;
    private final FieldNotes notes;

    public Markers(Knowledge k, FieldNotes notes) {
        this.k = k;
        this.notes = notes;
    }

    /** Where the player believes it is ({@code world}, {@code x}, {@code y}, {@code z}), or null when they don't know. */
    public static Map<String, Object> where(Entry e) {
        Belief b = e == null ? null : e.belief("located");
        Map<String, Object> p = b == null ? null : Obj.map(b.value());
        return p == null || Obj.str(p, "world") == null || !(p.get("x") instanceof Number) || !(p.get("z") instanceof Number) ? null : p;
    }

    /** The region an entry lies in (its subject's parent), if the player knows that place. */
    SubjectRef region(String player, Entry e) {
        Subject s = k.store().subject(e.subject);
        SubjectRef in = s == null ? null : s.parent;
        if (in == null || in.kind() != Kind.PLACE || in.equals(e.subject)) return null;
        Entry p = k.store().player(player).entry(in);
        return p != null && p.identity == Identity.KNOWN && p.display == Display.JOURNAL ? in : null;
    }

    /** The groups an entry is in, the player's own first. */
    List<String> groups(String player, Entry e) {
        List<String> out = new ArrayList<>(own(e));
        SubjectRef at = region(player, e);
        while (at != null && !out.contains(at.text()) && out.size() < 64) {
            out.add(at.text());
            Entry in = k.store().player(player).entry(at);
            at = in == null ? null : region(player, in);
        }
        for (Subject set : k.parents(e.subject)) {
            if (notes.revealed(player, set.ref)) out.add(set.ref.text());
        }
        for (Belief b : e.beliefs().values()) {
            Object v = b.value();
            if (!(v instanceof String) || !((String) v).startsWith("people:") || out.contains(v)) continue;
            Entry people = k.store().player(player).entry(SubjectRef.parse((String) v));
            if (people != null && people.identity == Identity.KNOWN) out.add((String) v);
        }
        return out;
    }

    /** The player's own groups an entry is in, as keys. */
    static List<String> own(Entry e) {
        List<String> out = new ArrayList<>();
        for (Entry.Tag t : e.tags()) {
            if (t.owner.equals(Knowledge.SELF) && t.tag.startsWith(GROUP)) out.add(t.tag);
        }
        return out;
    }

    /** Whether an entry with a position is on the player's map. */
    public boolean shown(String player, Entry e) {
        if (where(e) == null) return false;
        Map<String, Boolean> on = k.store().player(player).markers();
        if (on.isEmpty()) return false;
        Boolean own = on.get(e.subject.text());
        if (own != null) return own;
        for (String g : groups(player, e)) {
            if (Boolean.TRUE.equals(on.get(g))) return true;
        }
        return false;
    }

    /** Every group with a position in it, by key. */
    Map<String, Tally> tallies(String player, boolean operator) {
        Map<String, Tally> out = new TreeMap<>();
        for (Entry e : k.store().player(player).entries().values()) {
            if (where(e) == null || !FieldNotes.visible(e, operator)) continue;
            boolean shown = shown(player, e);
            for (String g : groups(player, e)) {
                Tally t = out.get(g);
                if (t == null) {
                    t = new Tally();
                    out.put(g, t);
                }
                t.located++;
                if (shown) t.shown++;
            }
        }
        return out;
    }

    /** A group's entries that have a position, in subject order. */
    List<Entry> members(String player, String group, boolean operator) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : k.store().player(player).entries().values()) {
            if (where(e) != null && FieldNotes.visible(e, operator) && groups(player, e).contains(group)) out.add(e);
        }
        return out;
    }

    /** Shows an entry's marker, or hides it. */
    void toggle(String player, SubjectRef subject) {
        Entry e = k.store().player(player).entry(subject);
        if (where(e) == null) return;
        boolean show = !shown(player, e);
        k.store().saveMarker(player, subject.text(), show);
        if (show) k.deed(player, subject, Knowledge.MARKED);
    }

    /**
     * Shows everything in a group, or, when it all is already, hides it. Its entries then follow the group, whatever was
     * chosen for each before, except that hiding keeps one hidden that another group would still show.
     */
    void toggleGroup(String player, String group, boolean operator) {
        List<Entry> in = members(player, group, operator);
        if (in.isEmpty()) return;
        boolean all = true;
        for (Entry e : in) all &= shown(player, e);
        boolean show = !all;
        k.store().saveMarker(player, group, show);
        for (Entry e : in) {
            String key = e.subject.text();
            if (k.store().player(player).markers().get(key) != null) k.store().saveMarker(player, key, null);
            if (shown(player, e) != show) k.store().saveMarker(player, key, show);
            if (show) k.deed(player, e.subject, Knowledge.MARKED);
        }
    }

    /** A group's name as kept: one line, single spaces, no longer than fits a row. Empty when there's nothing in it. */
    static String groupName(String typed) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; typed != null && i < typed.length() && b.length() < NAME_LENGTH; i++) {
            char c = typed.charAt(i);
            boolean space = c <= ' ';
            if (!space) b.append(c);
            else if (b.length() > 0 && b.charAt(b.length() - 1) != ' ') b.append(' ');
        }
        return b.toString().trim();
    }

    /** The player's own groups by key, in name order. */
    List<String> ownGroups(String player) {
        Map<String, String> out = new TreeMap<>();
        for (Entry e : k.store().player(player).entries().values()) {
            for (String g : own(e)) out.put(g.toLowerCase(Locale.ROOT), g);
        }
        return new ArrayList<>(out.values());
    }

    /** Puts an entry in one of the player's own groups, made by naming it. Returns its key, or null without a name. */
    String addTo(String player, SubjectRef subject, String typed) {
        String name = groupName(typed);
        Entry e = k.store().player(player).entry(subject);
        if (name.isEmpty() || e == null) return null;
        String key = GROUP + name;
        for (String g : ownGroups(player)) {
            if (g.equalsIgnoreCase(key)) key = g;
        }
        k.tag(player, subject.text(), key, Knowledge.SELF);
        return key;
    }

    /** Takes an entry out of one of the player's own groups. A group with nothing left in it is gone, its switch too. */
    void takeOut(String player, SubjectRef subject, String group) {
        if (group == null || !group.startsWith(GROUP)) return;
        k.untag(player, subject.text(), group, Knowledge.SELF);
        if (!ownGroups(player).contains(group) && k.store().player(player).markers().get(group) != null) k.store().saveMarker(player, group, null);
    }

    /** The markers on a player's map of one world, the first learned first. */
    public List<Drawn> drawn(String player, String world, FieldNotes.Names names) {
        if (k.store().player(player).markers().isEmpty() || !notes.settings.bool(knowitall.settings.Settings.MAP_MARKERS)) return Collections.emptyList();
        List<Entry> in = new ArrayList<>();
        for (Entry e : k.store().player(player).entries().values()) {
            Map<String, Object> p = where(e);
            if (p != null && Obj.str(p, "world").equals(world) && shown(player, e)) in.add(e);
        }
        Collections.sort(in, FieldNotes.AS_LEARNED);
        List<Drawn> out = new ArrayList<>();
        for (Entry e : in) {
            if (out.size() >= MAX_DRAWN) break;
            Map<String, Object> p = where(e);
            out.add(new Drawn(e.subject, notes.rowName(e, names), e.identity != Identity.KNOWN, Obj.num(p, "x", 0), Obj.num(p, "y", 0), Obj.num(p, "z", 0)));
        }
        return out;
    }
}
