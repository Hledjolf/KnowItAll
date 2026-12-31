package knowitall.notes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.TreeMap;
import knowitall.engine.Knowledge;
import knowitall.engine.Places;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.json.Obj;
import knowitall.model.Belief;
import knowitall.model.Entry;
import knowitall.model.Identity;
import knowitall.model.Subject;
import knowitall.notes.FieldNotes.Tab;
import knowitall.settings.Setting;
import knowitall.settings.Settings;

/**
 * One player's Field Notes screen (FIELD-NOTES-UI.md), game-neutral: its state (tab, search, selection) and the
 * {@link View} the adapter draws. Standard: "window state belongs in the core". The server builds every view from the
 * player's own knowledge layers and sends only that (CATALOGUE-AND-VISIBILITY.md §3, "the guard"): a row, an icon or a
 * name the player hasn't learned is never in a view, and search runs over known names only.
 * <p>Layout: tabs on top, each shown once it has something; on the left, the tab's rows, or for Materials a grid of
 * mini-icons with tooltips that the search box trims; on the right, the selected entry's page, and for a collection,
 * its members as mini-icons with ??? cells after the known ones.
 * <p>On Materials, things a player can't tell apart are one icon with one page ({@link Group}): a block and its item.
 * <p>On Places, a region's row opens to what lies in it, and the player's own groups come last. A row with a position
 * has a button that shows or hides its map marker, and a region's or a group's does that for all of it ({@link Markers}).
 * <p>A list or grid too long for one page is turned with two buttons; what's selected is always on the page shown.
 */
public final class NotesWindow {
    /** Cells and rows to a page. */
    public static final int MAX_CELLS = 400;
    public static final int MAX_ROWS = 200;

    /** Which item a subject's icon is: the adapter knows the game's icons (a block shows its item). Null: none. */
    public interface Icons {
        String itemFor(SubjectRef ref);
    }

    /** A mini-icon: the item drawn (or null: an empty cell), its tooltip name and line, and how it's shown. */
    public static final class Cell {
        public final String subject;
        public final String itemId;
        public final String name;
        public final String description;
        /** Known but not collected (a collection member), drawn greyed. */
        public final boolean dim;
        /** A ??? cell. */
        public final boolean unknown;
        public final boolean selected;

        /** Whether this cell looks the same as another, apart from being selected: the adapter then leaves it be. */
        public boolean looksLike(Cell o) {
            return o != null && Objects.equals(subject, o.subject) && Objects.equals(itemId, o.itemId) && name.equals(o.name)
                && description.equals(o.description) && dim == o.dim && unknown == o.unknown;
        }

        Cell(String subject, String itemId, String name, String description, boolean dim, boolean unknown, boolean selected) {
            this.subject = subject;
            this.itemId = itemId;
            this.name = name;
            this.description = description;
            this.dim = dim;
            this.unknown = unknown;
            this.selected = selected;
        }
    }

    /** A list row: what selecting it selects, its text, and how deep in a collection's tree it sits (0: a top row). */
    public static final class Row {
        /** The subject, or one of the player's own groups ({@link Markers#GROUP}). */
        public final String subject;
        public final String label;
        public final boolean selected;
        public final int depth;
        /** The row's marker button: null for none, else whether what it stands for is on the map. */
        public final Boolean marker;
        /** The marker button is for everything in the row's region or group, not for the row's own place. */
        public final boolean all;

        Row(String subject, String label, boolean selected, int depth) {
            this(subject, label, selected, depth, null, false);
        }

        Row(String subject, String label, boolean selected, int depth, Boolean marker, boolean all) {
            this.subject = subject;
            this.label = label;
            this.selected = selected;
            this.depth = depth;
            this.marker = marker;
            this.all = all;
        }

        /** On the Places tab: a zone, a heading or a group, which begins something new, as against a place on its own. */
        public boolean begins() {
            SubjectRef ref = SubjectRef.parse(subject);
            return depth == 0 && (ref == null || !Places.ours(ref));
        }

        /** Whether this row is the same as another, apart from being selected and what its marker button says. */
        public boolean looksLike(Row o) {
            return o != null && subject.equals(o.subject) && label.equals(o.label) && depth == o.depth && (marker == null) == (o.marker == null) && all == o.all;
        }
    }

    /** A tab button: shown only when it has something (or it's the open one). */
    public static final class TabButton {
        public final Tab tab;
        public final String label;
        public final boolean shown;
        public final boolean open;

        TabButton(Tab tab, String label, boolean shown, boolean open) {
            this.tab = tab;
            this.label = label;
            this.shown = shown;
            this.open = open;
        }
    }

    /** Everything on the screen. */
    public static final class View {
        public final List<TabButton> tabs = new ArrayList<>();
        public Tab tab;
        /** The left side is a grid ({@link #cells}) rather than rows. */
        public boolean grid;
        public final List<Cell> cells = new ArrayList<>();
        public final List<Row> rows = new ArrayList<>();
        /** An operator's switch: their window as the player sees it, with no truth on it, and whether it's on. */
        public boolean canViewAs;
        public boolean asPlayer;
        /** The Creatures tab's switch between "by type" and "A to Z" shows, and which it's on. */
        public boolean sortable;
        public boolean byType;
        public String count = "";
        public String heading = "";
        public String meta = "";
        public final List<String> lines = new ArrayList<>();
        /** For each line, how many of its first characters are its label, set in bold. */
        public final List<Integer> labels = new ArrayList<>();
        /** A collection's members, on the right; empty otherwise. */
        public final List<Cell> members = new ArrayList<>();
        public String membersTitle = "";
        /** The selected set or line is a song the player may sing (the Sing button). */
        public boolean canSing;
        /** The selected thing has drops to show as counts or in words (the Counts button), and which it is now. */
        public boolean canCount;
        public boolean counts;
        /** The selected thing's marker: null when the player doesn't know where it is, else whether it's on the map. */
        public Boolean marker;
        /** The same for everything in the selected region, collection, people or group. */
        public Boolean markers;
        /** The player's own groups the selected thing is in, by name; with {@link #marker} not null, it can join more. */
        public final List<String> groups = new ArrayList<>();
        /** The selected thing can have a name of the player's own (the Rename box), and the one it has now, or null. */
        public boolean canRename;
        public String ownName;
        /** The page of the list or grid, from 1, and how many there are. */
        public int page = 1;
        public int pages = 1;
        /** Operators (OPERATOR-SETTINGS.md §4): the Operators tab's button shows, and it's the one open. */
        public boolean opsTab;
        public boolean opsOpen;
        /** What the Operators tab's page offers: a player's notes to look at; the box with Forget, Grant, Correct and Give book; Mod Settings Manager's window. */
        public boolean opView;
        public boolean opTools;
        public boolean opSettings;
        /** Looking at a player's notes for an operator: back to the Operators tab, and forget what's selected for them. */
        public boolean opBack;
        public boolean opForgetThis;
        /** What a click in the lists under a picked player just put in the box, or null to leave the box as it is. */
        public String opText;
        /** This world's own settings, each with a button to use the server's: {line, key}. */
        public final List<String[]> opRows = new ArrayList<>();
    }

    private final Knowledge k;
    private final FieldNotes notes;
    private final String player;
    private final boolean operator;
    private Tab tab;
    private String search = "";
    private SubjectRef selected;
    /** One of the player's own groups is selected instead ({@link Markers#GROUP}), or null. */
    private String ownGroup;
    private int page;
    /** Turn to the page that has the selection: after it changes, not while the player leafs through. */
    private boolean follow;
    private boolean counts;
    /** The selection whose look-alikes have been marked as looked up with it; null after each new look. */
    private SubjectRef lookedUp;

    /** What the Operators tab needs from the game. */
    public interface Roster {
        /** Players online in the world these notes are of, by id. */
        List<String> online();

        /** Mod Settings Manager is there to open its window at KnowItAll's page. */
        boolean settingsWindow();

        /** How each mod's KnowItAll files loaded, in words. */
        List<String> sidecars();
    }

    /** Set by the adapter for an operator's window; null leaves out who's online and the mods' files. */
    public Roster roster;
    private boolean opsOpen;
    /** On the Operators tab: {@code op:world}, {@code op:settings} or {@code op:player:<id>}. */
    private String opSelected;
    /** What's selected is a zone, picked in the Places tab's list of what's underground. */
    private boolean selectedBelow;
    /** A forget waiting to be pressed again, as its command; null when none. */
    private String pendingForget;
    /** The lists under the picked player that are open: one of the pickers, and a kind within it; null when closed. */
    private String opPick;
    private Kind opKind;
    /** What was picked last, as the box has it, and whether the window still has to put it there. */
    private String opChosen;
    private boolean opPut;
    /** What the last operator's action said. */
    private final List<String> opSaid = new ArrayList<>();
    /** Looking at another player's notes, read only: the operator who is, and the player's name. Null in one's own notes. */
    private String viewer;
    private String viewingName;

    public NotesWindow(Knowledge k, FieldNotes notes, String player, boolean operator) {
        this.k = k;
        this.notes = notes;
        this.player = player;
        this.operator = operator;
    }

    /** An operator's read-only look at a player's notes, hidden entries included and marked (OPERATOR-SETTINGS.md §4). */
    public static NotesWindow viewing(Knowledge k, FieldNotes notes, String player, String operatorId, String name) {
        NotesWindow w = new NotesWindow(k, notes, player, true);
        w.viewer = operatorId;
        w.viewingName = name == null ? player : name;
        return w;
    }

    /** Read only: an operator looking at someone else's notes. */
    public boolean readOnly() {
        return viewer != null;
    }

    /** The player these notes are of. */
    public String player() {
        return player;
    }

    public Tab tab() {
        return tab;
    }

    public String search() {
        return search;
    }

    public SubjectRef selected() {
        return selected;
    }

    // ------------------------------------------------------------------ events

    public void openTab(String name) {
        Tab t = name == null ? null : Tab.of(name);
        if (t == null || t == tab && !opsOpen) return;
        opsOpen = false;
        tab = t;
        selected = null;
        ownGroup = null;
        search = "";
        page = 0;
    }

    public void search(String text) {
        String now = text == null ? "" : text;
        if (!now.equals(search)) page = 0;
        search = now;
    }

    /** Turns pages: forward or back. */
    public void turn(int by) {
        page += by;
        follow = false;
    }

    /** Where the player whose notes these are stands, as the adapter sees it: their building and region, marked on the Places tab. */
    public java.util.Set<SubjectRef> here = java.util.Collections.emptySet();

    /** Shows or hides the marker of a place, or with {@code all}, of everything in a region, a collection or a group. */
    public void mark(String key, boolean all) {
        if (viewer != null) return;
        SubjectRef ref = key == null ? null : SubjectRef.parse(key);
        if (key == null || (ref == null && !key.startsWith(Markers.GROUP))) return;
        if (ref != null) {
            Entry e = k.store().player(player).entry(ref);
            if (e == null || !FieldNotes.visible(e, sees())) return;
        }
        if (all) notes.markers.toggleGroup(player, key, sees());
        else if (ref != null) notes.markers.toggle(player, ref);
    }

    /** The same for what's selected. */
    public void markSelected(boolean all) {
        if (!notes.settings.bool(Settings.MAP_MARKERS)) return;
        if (ownGroup != null) mark(ownGroup, true);
        else if (selected != null) mark(selected.text(), all);
    }

    /** Puts the selected thing in one of the player's own groups, making it if need be. */
    public void joinGroup(String name) {
        if (viewer == null && selected != null && Markers.where(k.store().player(player).entry(selected)) != null) notes.markers.addTo(player, selected, name);
    }

    /**
     * The player's own name for what's selected (CONTRACT.md §12.7); an empty one takes it away. What to tell them, or
     * null when nothing is selected that can have one.
     */
    public String rename(String typed, FieldNotes.Names names) {
        if (selected == null || ownGroup != null || viewer != null) return null;
        String r = notes.rename(player, selected, typed, names);
        return r.startsWith("!") ? r.substring(1) : r;
    }

    /** Takes the selected thing out of one of the player's own groups. */
    public void leaveGroup(String name) {
        if (viewer == null && selected != null && name != null) notes.markers.takeOut(player, selected, Markers.GROUP + name);
    }

    /** Selects a subject, if it's on the open tab and the player may see it. Opens its tab when it's elsewhere. */
    public void select(String subjectText) {
        if (opsOpen) {
            if (subjectText != null && subjectText.startsWith(OPS)) {
                if (subjectText.startsWith(PICK)) {
                    pick(subjectText.substring(PICK.length()));
                    return;
                }
                if (!subjectText.equals(opSelected)) {
                    if (opPick != null) search = "";
                    opPick = null;
                    opKind = null;
                    opChosen = null;
                    opSaid.clear();
                    pendingForget = null;
                }
                opSelected = subjectText;
                follow = true;
            }
            return;
        }
        if (subjectText != null && subjectText.startsWith(Markers.GROUP)) {
            if (!notes.markers.ownGroups(player).contains(subjectText)) return;
            selected = null;
            ownGroup = subjectText;
            follow = true;
            return;
        }
        boolean below = subjectText != null && subjectText.startsWith(BELOW);
        SubjectRef ref = SubjectRef.parse(below ? subjectText.substring(BELOW.length()) : subjectText);
        if (ref == null) return;
        Entry e = k.store().player(player).entry(ref);
        if (e == null || !FieldNotes.visible(e, sees())) {
            // A collection member the player knows nothing of can't be selected.
            return;
        }
        SubjectRef in = notes.foldedInto(player, e);
        if (in != null) { // a landmark in a building: the building's page has both
            ref = in;
            e = k.store().player(player).entry(in);
        }
        Tab t = FieldNotes.tab(e);
        if (t != null && t != tab) {
            tab = t;
            search = "";
            page = 0;
        }
        selected = ref;
        selectedBelow = below;
        ownGroup = null;
        follow = true;
        lookedUp = null;
        if (viewer == null) k.deed(player, ref, Knowledge.LOOKED_UP);
        else pendingForget = null;
    }

    // ------------------------------------------------------------------ operators (OPERATOR-SETTINGS.md §4)

    /** The Operators tab's rows start with this: {@code op:world}, {@code op:settings}, {@code op:player:<id>}. */
    public static final String OPS = "op:";

    /** A row of the lists under a picked player: {@code op:pick:known}, {@code op:pick:kind:item}, {@code op:pick:put:<text>}. */
    static final String PICK = OPS + "pick:";
    private static final String KNOWN = "known";
    private static final String ANY = "any";
    private static final String BOOKS = "books";
    /** How many finds a search through the whole game shows: past that, a longer word is the way. */
    private static final int MOST_FOUND = 100;

    /** Opens or closes one of the lists under the picked player, or puts what was clicked in the box. */
    private void pick(String what) {
        if (opPlayer() == null) return;
        pendingForget = null;
        if (what.startsWith("put:")) {
            opChosen = what.substring(4);
            opPut = true;
            return;
        }
        if (what.startsWith("kind:")) {
            Kind kind = Kind.of(what.substring(5));
            opKind = kind == opKind ? null : kind;
            return;
        }
        opPick = what.equals(opPick) || !java.util.Arrays.asList(KNOWN, ANY, BOOKS).contains(what) ? null : what;
        opKind = null;
        opChosen = null;
        search = "";
    }

    /** The facts an operator is offered to grant on a kind of thing, as the box takes them. */
    private static String[] grants(Kind kind) {
        switch (kind) {
            case CREATURE:
                return new String[] {"encountered true", "hostile true", "hostile false"};
            case ITEM:
                return new String[] {"encountered true", "edible true"};
            case BLOCK:
                return new String[] {"encountered true", "harvestable true"};
            case PLACE:
                return new String[] {"visited true", "exists true"};
            case LORE:
            case TUNE:
                return new String[] {"known true"};
            case BOOK:
                return new String[] {"learned true"};
            default:
                return new String[] {"exists true"};
        }
    }

    private Row put(String text, String label, int depth) {
        return new Row(PICK + "put:" + text, label, text.equals(opChosen), depth);
    }

    /** A thing to pick, and once it's picked, the facts that can be granted on it. */
    private void choice(List<Row> out, SubjectRef ref, String label, int depth) {
        out.add(put(ref.text(), label, depth));
        if (opChosen == null || !(opChosen.equals(ref.text()) || opChosen.startsWith(ref.text() + " ")) || ref.kind() == Kind.SET) return;
        for (String g : grants(ref.kind())) out.add(put(ref.text() + " " + g, "to grant: " + g.replace(" true", ": yes").replace(" false", ": no"), depth + 1));
    }

    /** The lists under the picked player: what they know (to forget), anything in the game (to grant), and books (to give). */
    private void pickers(List<Row> out, String player, FieldNotes.Names names) {
        String q = search.trim().toLowerCase(Locale.ROOT);
        out.add(new Row(PICK + KNOWN, "What they know", false, 1));
        if (KNOWN.equals(opPick)) {
            out.add(put("all", "Start their notes over", 2));
            Map<Kind, List<Object[]>> by = new java.util.TreeMap<>();
            for (Entry e : k.store().player(player).entries().values()) {
                String label = notes.name(e.subject, names);
                if (!q.isEmpty() && !label.toLowerCase(Locale.ROOT).contains(q) && !e.subject.text().toLowerCase(Locale.ROOT).contains(q)) continue;
                by.computeIfAbsent(e.subject.kind(), x -> new ArrayList<>()).add(new Object[] {label, e.subject});
            }
            for (Map.Entry<Kind, List<Object[]>> b : by.entrySet()) {
                String kind = b.getKey().text();
                boolean open = b.getKey() == opKind || !q.isEmpty();
                out.add(new Row(PICK + "kind:" + kind, FieldNotes.capital(kind) + " (" + b.getValue().size() + ")", false, 2));
                if (!open) continue;
                if (q.isEmpty()) out.add(put("kind:" + kind, "Start over with " + FieldNotes.many(b.getKey()), 3));
                sort(b.getValue());
                for (Object[] x : b.getValue()) choice(out, (SubjectRef) x[1], (String) x[0], 3);
            }
        }
        out.add(new Row(PICK + ANY, "Anything in the game", false, 1));
        if (ANY.equals(opPick)) {
            if (q.length() < 3) {
                out.add(new Row(PICK + ANY, "Type three letters or more in the search box", false, 2));
            } else {
                List<Object[]> found = new ArrayList<>();
                for (Subject s : k.store().subjects()) {
                    if (s.status() != knowitall.model.SubjectStatus.PRESENT) continue;
                    String label = notes.name(s.ref, names);
                    if (label.toLowerCase(Locale.ROOT).contains(q) || s.ref.text().toLowerCase(Locale.ROOT).contains(q)) found.add(new Object[] {label, s.ref});
                }
                sort(found);
                for (Object[] x : found.subList(0, Math.min(MOST_FOUND, found.size()))) {
                    SubjectRef ref = (SubjectRef) x[1];
                    choice(out, ref, x[0] + " (" + ref.kind().text() + ")", 2);
                }
                if (found.isEmpty()) out.add(new Row(PICK + ANY, "Nothing by that name", false, 2));
                if (found.size() > MOST_FOUND) out.add(new Row(PICK + ANY, (found.size() - MOST_FOUND) + " more: type more of the name", false, 2));
            }
        }
        List<Object[]> books = new ArrayList<>();
        for (String id : notes.bookIds()) {
            SubjectRef ref = SubjectRef.parse(id);
            String label = notes.name(ref, names);
            if (BOOKS.equals(opPick) && !q.isEmpty() && !label.toLowerCase(Locale.ROOT).contains(q) && !id.toLowerCase(Locale.ROOT).contains(q)) continue;
            books.add(new Object[] {label, ref});
        }
        if (books.isEmpty() && !BOOKS.equals(opPick)) return;
        out.add(new Row(PICK + BOOKS, "Books to give", false, 1));
        if (!BOOKS.equals(opPick)) return;
        sort(books);
        for (Object[] x : books) out.add(put(((SubjectRef) x[1]).text(), (String) x[0], 2));
    }

    /** By name, then by id: two things can share a name. */
    private static void sort(List<Object[]> l) {
        l.sort(java.util.Comparator.<Object[], String>comparing(x -> ((String) x[0]).toLowerCase(Locale.ROOT)).thenComparing(x -> ((SubjectRef) x[1]).text()));
    }

    /** Opens the Operators tab: an operator's own notes only. */
    public void openOperators() {
        if (!operator || viewer != null || opsOpen) return;
        opsOpen = true;
        opSelected = OPS + "world";
        opSaid.clear();
        pendingForget = null;
        search = "";
        page = 0;
    }

    /** The player picked on the Operators tab, or the one these notes are of when an operator is looking at them. */
    public String opPlayer() {
        if (viewer != null) return player;
        return opsOpen && opSelected != null && opSelected.startsWith(OPS + "player:") ? opSelected.substring((OPS + "player:").length()) : null;
    }

    /**
     * An operator's action from the Operators tab, run as its {@code /fieldnotes op} command so the two never disagree:
     * {@code forget}, {@code grant}, {@code correct} or {@code give} with what was typed, for the picked player;
     * {@code forgetthis}, the selected entry of the player whose notes are open; {@code clear}, this world's own value of
     * a setting. A forget asks to be pressed again first, unless {@code Operators.ForgetNeedsConfirm} is off. The reply
     * says what happened; the adapter gives a book it names and saves changed settings. Null when there's nothing to do.
     */
    public FieldNotes.Reply operate(String action, String text, FieldNotes.Names names) {
        if (!operator) return null;
        String typed = text == null ? "" : text.trim();
        String target = opPlayer();
        String line;
        switch (action) {
            case "clear":
                if (!opsOpen || typed.isEmpty()) return null;
                line = "op set " + typed + " default";
                break;
            case "forget":
            case "forgetthis": {
                String what = action.equals("forgetthis") ? (selected == null ? "" : selected.text()) : typed;
                if (target == null || what.isEmpty()) return null;
                line = "op forget " + target + " " + what;
                if (notes.settings.bool(Settings.FORGET_CONFIRM) && !line.equals(pendingForget)) {
                    pendingForget = line;
                    FieldNotes.Reply ask = new FieldNotes.Reply();
                    String again = " Press " + (action.equals("forgetthis") ? "\"Forget this for them\"" : "Forget") + " again to go ahead.";
                    SubjectRef place = SubjectRef.parse(what);
                    // Field Notes' forget never reaches Proscenium: the place stays, only the player's notes change.
                    if (place != null && Places.ours(place)) {
                        String name = notes.knownName(target, place, names);
                        ask.lines.add("Forget " + (name == null ? what : name) + " from " + who(target, names) + "'s Field Notes? "
                            + FieldNotes.ONLY_NOTES + again);
                    } else if (FieldNotes.clears(who(target, names), what, false) != null) {
                        boolean places = what.equalsIgnoreCase("all") || what.equals("kind:place");
                        ask.lines.add(FieldNotes.clears(who(target, names), what, false) + "? This can't be undone."
                            + (places ? " " + FieldNotes.ONLY_NOTES_ALL : "") + again);
                    } else {
                        ask.lines.add("Forget " + what + " for " + who(target, names) + "? This can't be undone." + again);
                    }
                    said(ask);
                    return ask;
                }
                pendingForget = null;
                break;
            }
            case "grant":
            case "correct":
                if (target == null || typed.isEmpty()) return null;
                line = "op " + action + " " + target + " " + typed;
                break;
            case "give":
                if (target == null || typed.isEmpty()) return null;
                line = "op givebook " + target + " " + typed;
                break;
            default:
                return null;
        }
        FieldNotes.Reply r = notes.run(line, env(viewer != null ? viewer : player, target, names));
        said(r);
        return r;
    }

    /** A forget is waiting to be pressed again: what was typed should stay in the box. */
    public boolean confirming() {
        return pendingForget != null;
    }

    private void said(FieldNotes.Reply r) {
        opSaid.clear();
        opSaid.addAll(r.lines);
    }

    /** Opens on one subject with its counts: Inspect (decision 13). */
    public void inspect(String subjectText) {
        counts = true;
        select(subjectText);
    }

    /** Shows drops as counts, or back in words. */
    public void toggleCounts() {
        counts = !counts;
    }

    // ------------------------------------------------------------------ look-alikes

    /**
     * One icon on Materials: entries of different kinds with the same icon and the same name (a block and its item, a
     * book and its sheet of paper). Two of one kind stay apart, and the later one's label says how it differs
     * ("Mature Wheat (Eternal)").
     */
    private static final class Group {
        final List<Entry> entries = new ArrayList<>();
        final String icon;
        String label;

        Group(String icon, String label) {
            this.icon = icon;
            this.label = label;
        }

        boolean has(Kind kind) {
            for (Entry e : entries) {
                if (e.subject.kind() == kind) return true;
            }
            return false;
        }

        boolean has(SubjectRef ref) {
            for (Entry e : entries) {
                if (e.subject.equals(ref)) return true;
            }
            return false;
        }

        /** What a click on the icon selects: the item, if it's one of them. */
        SubjectRef main() {
            for (Entry e : entries) {
                if (e.subject.kind() == Kind.ITEM) return e.subject;
            }
            return entries.get(0).subject;
        }

        /** In the order their page tells of them: the block first, with what it gives, then the item. */
        List<SubjectRef> refs() {
            List<SubjectRef> out = new ArrayList<>();
            for (Entry e : entries) {
                if (e.subject.kind() == Kind.BLOCK) out.add(0, e.subject);
                else out.add(e.subject);
            }
            return out;
        }
    }

    /** The Materials tab's icons, in the order first learned. */
    private List<Group> groups(FieldNotes.Names names, Icons icons) {
        List<Group> out = new ArrayList<>();
        Map<String, List<Group>> alike = new TreeMap<>();
        for (Entry e : notes.rows(player, Tab.MATERIALS, sees())) {
            String icon = icons.itemFor(e.subject);
            String name = notes.rowName(e, names);
            List<Group> same = alike.computeIfAbsent(name + "\n" + icon, x -> new ArrayList<>());
            Group g = null;
            for (Group x : same) {
                if (g == null && !x.has(e.subject.kind())) g = x;
            }
            if (g == null) {
                g = new Group(icon, name);
                same.add(g);
                out.add(g);
            }
            g.entries.add(e);
        }
        for (List<Group> same : alike.values()) {
            if (same.size() > 1) tellApart(same);
        }
        return out;
    }

    /** Adds to each label the words of its id that the plainest one's id doesn't have. */
    private static void tellApart(List<Group> same) {
        List<SubjectRef> refs = new ArrayList<>();
        for (Group g : same) refs.add(g.main());
        List<String> plain = plainest(refs);
        for (Group g : same) g.label += besides(plain, g.main());
    }

    /** The words of the shortest id among these. */
    private static List<String> plainest(List<SubjectRef> refs) {
        List<String> plain = null;
        for (SubjectRef r : refs) {
            List<String> w = idWords(r);
            if (plain == null || w.size() < plain.size()) plain = w;
        }
        return plain;
    }

    /** The words an id has and the plainest one hasn't: " (Eternal)", or nothing. */
    private static String besides(List<String> plain, SubjectRef ref) {
        StringBuilder extra = new StringBuilder();
        for (String w : idWords(ref)) {
            if (!plain.contains(w)) extra.append(extra.length() == 0 ? "" : " ").append(w);
        }
        return extra.length() == 0 ? "" : " (" + extra + ")";
    }

    private static List<String> idWords(SubjectRef ref) {
        List<String> out = new ArrayList<>();
        StringBuilder w = new StringBuilder();
        String id = ref.id() + "_";
        for (int i = id.lastIndexOf('/') + 1; i < id.length(); i++) {
            if (id.charAt(i) != '_') {
                w.append(id.charAt(i));
            } else {
                if (w.length() > 0) out.add(w.toString());
                w.setLength(0);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ the view

    public View view(FieldNotes.Names names, Icons icons) {
        View v = new View();
        List<Group> groups = groups(names, icons);
        int[] counts = new int[Tab.values().length];
        for (Tab t : Tab.values()) counts[t.ordinal()] = t == Tab.MATERIALS ? groups.size() : notes.rows(player, t, sees()).size();
        if (tab == null || counts[tab.ordinal()] == 0) {
            for (Tab t : Tab.values()) {
                if (counts[t.ordinal()] > 0 && (tab == null || counts[tab.ordinal()] == 0)) {
                    tab = t;
                    break;
                }
            }
        }
        if (tab == null) tab = Tab.MATERIALS;
        v.tab = tab;
        for (Tab t : Tab.values()) {
            int n = counts[t.ordinal()];
            v.tabs.add(new TabButton(t, t.title + (n > 0 ? " " + n : ""), n > 0 || t == tab, t == tab && !opsOpen));
        }
        v.opsTab = operator && viewer == null;
        v.canViewAs = operator && viewer == null && !opsOpen;
        v.asPlayer = operator && asPlayer();
        v.opsOpen = opsOpen;
        if (opsOpen) {
            operators(v, names);
            follow = false;
            return v;
        }
        String q = search.toLowerCase(Locale.ROOT);
        v.grid = tab == Tab.MATERIALS;
        List<Entry> rows = new ArrayList<>();
        List<Group> found = new ArrayList<>();
        Map<SubjectRef, String> labels = tab == Tab.CREATURES || tab == Tab.PEOPLES ? apart(allCreatures(), names) : Collections.<SubjectRef, String>emptyMap();
        v.sortable = tab == Tab.CREATURES;
        v.byType = byType();
        if (v.grid) {
            for (Group g : groups) {
                if (q.isEmpty() || g.label.toLowerCase(Locale.ROOT).indexOf(q) >= 0) found.add(g);
            }
        } else {
            Map<SubjectRef, List<SubjectRef>> folded = tab == Tab.PLACES && !q.isEmpty() ? notes.folded(player) : Collections.<SubjectRef, List<SubjectRef>>emptyMap();
            List<Entry> pool = new ArrayList<>(notes.rows(player, tab, sees()));
            // A search on Creatures finds a people's kinds too, wherever they're listed.
            if (tab == Tab.CREATURES && !q.isEmpty()) {
                for (Entry e : notes.rows(player, Tab.PEOPLES, sees())) {
                    if (e.subject.kind() == Kind.CREATURE) pool.add(e);
                }
            }
            for (Entry e : pool) {
                if (q.isEmpty() || label(e, labels, names).toLowerCase(Locale.ROOT).indexOf(q) >= 0 || foldedMatch(folded.get(e.subject), q, names)) rows.add(e);
            }
        }
        int total = counts[tab.ordinal()];
        int matches = v.grid ? found.size() : rows.size();
        if (total == 0) {
            v.count = "Nothing here yet.";
        } else {
            v.count = q.isEmpty() ? total + (total == 1 ? " entry" : " entries") : matches + " of " + total + " match";
        }
        // With one match left, it's the one the player is after: the same as clicking it.
        if (matches == 1 && !q.isEmpty()) {
            SubjectRef only = v.grid ? found.get(0).main() : rows.get(0).subject;
            if (v.grid ? !found.get(0).has(selected) : !only.equals(selected)) select(only.text());
        }
        if (v.grid) {
            int at = -1;
            for (int i = 0; i < found.size() && selected != null; i++) {
                if (found.get(i).has(selected)) at = i;
            }
            for (int i = turnTo(v, found.size(), MAX_CELLS, at); i < found.size() && v.cells.size() < MAX_CELLS; i++) {
                Group g = found.get(i);
                v.cells.add(new Cell(g.main().text(), g.icon, g.label, tooltip(g), false, false, g.has(selected)));
            }
        } else {
            List<Row> all = new ArrayList<>();
            if (tab == Tab.PLACES) {
                places(all, rows, q, names);
            } else if (tab == Tab.CREATURES && q.isEmpty()) {
                creatures(all, rows, labels, names);
            } else if (tab == Tab.PEOPLES && q.isEmpty()) {
                peoples(all, rows, labels, names);
            } else if (tab == Tab.CREATURES || tab == Tab.PEOPLES) {
                for (Entry e : az(rows, labels, names)) all.add(row(e, labels, names, 0)); // a search: one plain list, A to Z
            } else {
                List<SubjectRef> path = tab == Tab.COLLECTIONS ? path() : new ArrayList<SubjectRef>();
                for (Entry e : rows) {
                    all.add(new Row(e.subject.text(), label(e, labels, names) + rowExtra(e), e.subject.equals(selected), 0));
                    if (path.contains(e.subject)) tree(all, e.subject, path, names, 1);
                }
            }
            int at = -1;
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).selected) at = i;
            }
            int from = turnTo(v, all.size(), MAX_ROWS, at);
            v.rows.addAll(all.subList(from, Math.min(all.size(), from + MAX_ROWS)));
        }
        follow = false;
        Group shown = null;
        for (Group g : groups) {
            if (v.grid && g.has(selected)) shown = g;
        }
        detail(v, shown, names, icons);
        if (!notes.settings.bool(Settings.MAP_MARKERS)) {
            v.marker = null;
            v.markers = null;
            v.groups.clear();
        }
        if (selected != null && labels.containsKey(selected)) v.heading = labels.get(selected);
        if (viewer != null) {
            v.canRename = false;
            v.ownName = null;
            v.marker = null;
            v.markers = null;
            v.groups.clear();
            v.canSing = false;
            v.opBack = true;
            v.opForgetThis = selected != null;
            v.meta = "Viewing " + viewingName + "'s notes, read only." + (v.meta == null || v.meta.isEmpty() ? "" : " " + v.meta);
            for (int i = opSaid.size() - 1; i >= 0; i--) {
                v.lines.add(0, opSaid.get(i));
                v.labels.add(0, 0);
            }
        }
        return v;
    }

    /** What the Operators tab calls a player: their name now, else the last they played under here, else their id. */
    private String who(String id, FieldNotes.Names names) {
        String n = names.person(id);
        if (n == null) n = notes.players.last(id);
        return n == null ? id : n;
    }

    /** The Operators tab: this world, the settings and each player on the left; on the right, the one picked. */
    private void operators(View v, FieldNotes.Names names) {
        v.grid = false;
        Set<String> on = new LinkedHashSet<>(roster == null ? Collections.<String>emptyList() : roster.online());
        List<String> ids = new ArrayList<>(on);
        for (String p : k.store().players()) {
            if (!on.contains(p)) ids.add(p);
        }
        String q = search.toLowerCase(Locale.ROOT);
        List<Row> all = new ArrayList<>();
        all.add(new Row(OPS + "world", "This world", (OPS + "world").equals(opSelected), 0));
        all.add(new Row(OPS + "settings", "Settings", (OPS + "settings").equals(opSelected), 0));
        for (String id : ids) {
            String label = who(id, names) + (on.contains(id) ? ", online" : "");
            boolean open = (OPS + "player:" + id).equals(opSelected);
            // With one of their lists open, the search is through that.
            if (!q.isEmpty() && !(open && opPick != null) && label.toLowerCase(Locale.ROOT).indexOf(q) < 0) continue;
            all.add(new Row(OPS + "player:" + id, label, open, 0));
            if (open) pickers(all, id, names);
        }
        v.count = ids.size() + (ids.size() == 1 ? " player" : " players") + (on.isEmpty() ? "" : ", " + on.size() + " online");
        int at = -1;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).selected) at = i;
        }
        int from = turnTo(v, all.size(), MAX_ROWS, at);
        v.rows.addAll(all.subList(from, Math.min(all.size(), from + MAX_ROWS)));
        for (String s : opSaid) line(v, "", s);
        String picked = opPlayer();
        if ((OPS + "settings").equals(opSelected)) {
            v.opSettings = roster != null && roster.settingsWindow();
            v.heading = "Settings";
            v.meta = "For the whole server, unless this world has its own. " + (v.opSettings ? "Change them in Mod Settings Manager's window,"
                : "Change them in the server's config.json,") + " or for this world only with /fieldnotes op set <setting> <value>.";
            String section = null;
            for (Setting s : Settings.ALL) {
                if (!s.section().equals(section)) {
                    section = s.section();
                    for (String[] sec : Settings.SECTIONS) {
                        if (sec[0].equals(section)) line(v, sec[1] + ":", "");
                    }
                }
                line(v, "", notes.settingLine(s));
            }
        } else if (picked != null) {
            v.heading = who(picked, names);
            v.meta = (on.contains(picked) ? "Online. " : "Not online. ") + "Look at their notes as they see them. Or pick from the lists under their name, or type in the box, and press a button.";
            v.opView = true;
            v.opTools = true;
            if (opPut) v.opText = opChosen;
            opPut = false;
            line(v, "Id:", " " + picked);
            List<String> also = new ArrayList<>(notes.players.all(picked));
            also.remove(v.heading);
            if (!also.isEmpty()) line(v, "Also played as:", " " + String.join(", ", also) + ".");
            FieldNotes.Reply r = notes.run("op inspect " + picked, env(player, picked, names));
            for (String l : r.lines) line(v, "", l);
            List<String> books = notes.bookIds();
            if (!books.isEmpty()) line(v, "Books to give:", " " + books.size() + ", in the list under their name.");
            line(v, "In the box:", " a subject, set:<id>, kind:<kind> or all, then Forget; a subject, a fact and a value, then Grant or Correct; a book, then Give book.");
        } else {
            opSelected = OPS + "world";
            v.heading = "This world";
            v.meta = "Its own settings, what's gone from the game, and each mod's KnowItAll files.";
            Map<String, Object> own = notes.settings.overrides();
            if (own.isEmpty()) line(v, "Settings:", " all the server's. /fieldnotes op set <setting> <value> gives this world one of its own.");
            else line(v, "Settings of its own:", " " + own.size() + ", each with a button to use the server's again.");
            for (String key : own.keySet()) v.opRows.add(new String[] {notes.settingLine(Settings.find(key)).trim(), key});
            List<String> gone = new ArrayList<>();
            for (Subject s : k.store().subjects()) {
                if (s.status() == knowitall.model.SubjectStatus.DORMANT) gone.add(s.ref.text());
            }
            line(v, "Gone from the game:", gone.isEmpty() ? " nothing." : " " + gone.size() + ", kept and never deleted, in case they come back: "
                + String.join(", ", gone.subList(0, Math.min(10, gone.size()))) + (gone.size() > 10 ? " and " + (gone.size() - 10) + " more." : "."));
            if (roster != null) {
                line(v, "Mods' KnowItAll files:", "");
                for (String s : roster.sidecars()) line(v, "", "  " + s);
            }
            line(v, "Forgetting:", " always written to the player's history, with who did it and when.");
        }
    }

    private static void line(View v, String bold, String rest) {
        v.lines.add(bold + rest);
        v.labels.add(bold.length());
    }

    private static FieldNotes.Env env(String actor, String target, FieldNotes.Names names) {
        return new FieldNotes.Env() {
            public String actor() {
                return actor;
            }

            public boolean operator() {
                return true;
            }

            public String playerId(String n) {
                return n.equals(target) ? target : null;
            }

            public FieldNotes.Names names() {
                return names;
            }
        };
    }

    /** Settles which page is shown, the selection's ({@code at}, or -1) if it has just changed; returns its first index. */
    private int turnTo(View v, int size, int perPage, int at) {
        v.pages = Math.max(1, (size + perPage - 1) / perPage);
        if (follow && at >= 0) page = at / perPage;
        page = Math.max(0, Math.min(page, v.pages - 1));
        v.page = page + 1;
        return page * perPage;
    }

    /**
     * The Places tab: each region the player knows, opening to what lies in it when it or something in it is selected;
     * then the player's own groups. A search finds places wherever they lie, so it gives a plain list.
     */
    private void places(List<Row> out, List<Entry> rows, String q, FieldNotes.Names names) {
        // Surface and underground, each a list of its own, grouped by zone (FIELD-NOTES-UI.md). A search gives one plain list.
        List<Entry> below = new ArrayList<>();
        for (Entry e : rows) {
            if (Places.underground(k.store().subject(e.subject))) below.add(e);
        }
        if (below.isEmpty() || !q.isEmpty()) {
            placeList(out, rows, q, names, false, true);
        } else {
            List<Entry> above = new ArrayList<>(rows);
            above.removeAll(below);
            boolean chosenBelow = selectedBelow;
            for (Entry e : below) chosenBelow |= e.subject.equals(selected);
            out.add(new Row(SURFACE, "Surface", false, 0));
            placeList(out, above, q, names, false, !chosenBelow);
            out.add(new Row(UNDERGROUND, "Underground", false, 0));
            Set<SubjectRef> with = new java.util.HashSet<>();
            for (Entry e : below) with.add(e.subject);
            List<Entry> under = new ArrayList<>();
            for (Entry e : rows) {
                if (with.contains(e.subject) || holdsAny(e.subject, below)) under.add(e); // and the zones they lie in
            }
            placeList(out, under, q, names, true, chosenBelow);
        }
        for (String g : notes.markers.ownGroups(player)) {
            String name = g.substring(Markers.GROUP.length());
            if (!q.isEmpty() && name.toLowerCase(Locale.ROOT).indexOf(q) < 0) continue;
            boolean open = g.equals(ownGroup);
            Markers.Tally t = tallies().get(g);
            out.add(new Row(g, "Your group: " + name + "  " + (t == null ? 0 : t.located), open, 0, t == null ? null : t.all(), true));
        }
    }

    /** An operator's choice to see their window as a player does, kept with their marker switches: true is as a player. */
    static final String AS_PLAYER = "pref:as-player";

    boolean asPlayer() {
        return Boolean.TRUE.equals(k.store().player(viewer != null ? viewer : player).markers().get(AS_PLAYER));
    }

    /** Whether this window shows what only operators see: the truth, hidden entries, a ???'s name. */
    private boolean sees() {
        return operator && !asPlayer();
    }

    /** Switches an operator's window between the truth and what the player sees, for good. */
    public void toggleAsPlayer() {
        if (!operator) return;
        k.store().saveMarker(player, AS_PLAYER, asPlayer() ? null : Boolean.TRUE);
        follow = true;
    }

    /** The Creatures tab's headings: rows that select nothing. */
    static final String TYPE = "heading:type:";
    /** Where a creature with no heading of its own goes, after the rest. */
    static final String OTHER = "Other";
    /** The player's choice of how the Creatures tab is listed, kept with their marker switches: true is A to Z, absent by type. */
    static final String ORDER = "pref:creatures-a-z";

    public boolean byType() {
        return !Boolean.TRUE.equals(k.store().player(player).markers().get(ORDER));
    }

    /** Switches the Creatures tab between by type and A to Z, for good. */
    public void toggleOrder() {
        k.store().saveMarker(player, ORDER, byType() ? Boolean.TRUE : null);
        follow = true;
    }

    /** Every creature the player has a row for, on either tab: alike names are told apart across both. */
    private List<Entry> allCreatures() {
        List<Entry> out = new ArrayList<>(notes.rows(player, Tab.CREATURES, sees()));
        for (Entry e : notes.rows(player, Tab.PEOPLES, sees())) {
            if (e.subject.kind() == Kind.CREATURE) out.add(e);
        }
        return out;
    }

    private Row row(Entry e, Map<SubjectRef, String> labels, FieldNotes.Names names, int depth) {
        return new Row(e.subject.text(), label(e, labels, names) + rowExtra(e), e.subject.equals(selected), depth);
    }

    private List<Entry> az(List<Entry> rows, Map<SubjectRef, String> labels, FieldNotes.Names names) {
        List<Entry> out = new ArrayList<>(rows);
        out.sort((a, b) -> {
            int c = label(a, labels, names).compareToIgnoreCase(label(b, labels, names));
            return c != 0 ? c : a.subject.compareTo(b.subject);
        });
        return out;
    }

    /**
     * The Creatures tab: by type, the game's own grouping of creatures, types and creatures each A to Z;
     * or every creature A to Z. The player chooses, and it stays chosen. A people's kinds are on the Peoples tab.
     */
    private void creatures(List<Row> out, List<Entry> rows, Map<SubjectRef, String> labels, FieldNotes.Names names) {
        List<Entry> sorted = az(rows, labels, names);
        if (!byType()) {
            for (Entry e : sorted) out.add(row(e, labels, names, 0));
            return;
        }
        Map<String, List<Entry>> by = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        List<Entry> other = new ArrayList<>();
        for (Entry e : sorted) {
            Subject s = k.store().subject(e.subject);
            Object h = s == null ? null : s.fact(Knowledge.HEADING);
            if (h instanceof String && !((String) h).trim().isEmpty()) by.computeIfAbsent(((String) h).trim(), x -> new ArrayList<>()).add(e);
            else other.add(e);
        }
        if (by.isEmpty()) { // nothing has a type: a heading over everything says nothing
            for (Entry e : sorted) out.add(row(e, labels, names, 0));
            return;
        }
        if (!other.isEmpty()) by.remove(OTHER);
        for (Map.Entry<String, List<Entry>> h : by.entrySet()) heading(out, h.getKey(), h.getValue(), labels, names);
        if (!other.isEmpty()) heading(out, OTHER, other, labels, names);
    }

    private void heading(List<Row> out, String name, List<Entry> under, Map<SubjectRef, String> labels, FieldNotes.Names names) {
        out.add(new Row(TYPE + name, name, false, 0));
        for (Entry e : under) out.add(row(e, labels, names, 1));
    }

    /**
     * The Peoples tab (FIELD-NOTES-UI.md, "Creatures and Peoples"): each people A to Z, opening to its kinds, A to Z, when it
     * or one of them is selected. A kind whose people isn't in the notes is listed on its own.
     */
    private void peoples(List<Row> out, List<Entry> rows, Map<SubjectRef, String> labels, FieldNotes.Names names) {
        List<Entry> peoples = new ArrayList<>();
        Map<SubjectRef, List<Entry>> kinds = new TreeMap<>();
        List<Entry> loose = new ArrayList<>();
        for (Entry e : rows) {
            SubjectRef of = FieldNotes.people(e);
            if (e.subject.kind() == Kind.PEOPLE) peoples.add(e);
            else if (of != null) kinds.computeIfAbsent(of, x -> new ArrayList<>()).add(e);
            else loose.add(e);
        }
        Set<SubjectRef> listed = new java.util.HashSet<>();
        for (Entry p : az(peoples, labels, names)) {
            listed.add(p.subject);
            out.add(row(p, labels, names, 0));
            List<Entry> its = az(kinds.getOrDefault(p.subject, Collections.<Entry>emptyList()), labels, names);
            boolean open = p.subject.equals(selected);
            for (Entry x : its) open |= x.subject.equals(selected);
            if (open) for (Entry x : its) out.add(row(x, labels, names, 1));
        }
        for (Map.Entry<SubjectRef, List<Entry>> e : kinds.entrySet()) {
            if (!listed.contains(e.getKey())) loose.addAll(e.getValue());
        }
        for (Entry e : az(loose, labels, names)) out.add(row(e, labels, names, 0));
    }

    /** The headings of the Places tab's two lists: rows that select nothing. */
    static final String SURFACE = "heading:surface";
    static final String UNDERGROUND = "heading:underground";
    /** What a row's subject begins with when it's a zone's second row, for its places below ground. */
    static final String BELOW = "below:";

    private Map<String, Markers.Tally> tallies() {
        return notes.markers.tallies(player, sees());
    }

    /** Some of these lie in it, at any depth. */
    private boolean holdsAny(SubjectRef region, List<Entry> of) {
        for (Entry e : of) {
            Entry at = e;
            for (int i = 0; i < 16 && at != null; i++) {
                SubjectRef up = notes.markers.region(player, at);
                if (up == null) break;
                if (up.equals(region)) return true;
                at = k.store().player(player).entry(up);
            }
        }
        return false;
    }

    /** One list of places. {@code below}: the list of those underground; {@code open}: whether what's selected was picked in this list. */
    private void placeList(List<Row> out, List<Entry> rows, String q, FieldNotes.Names names, boolean below, boolean open) {
        Map<String, Markers.Tally> tallies = tallies();
        Map<SubjectRef, List<Entry>> in = new TreeMap<>();
        List<Entry> top = new ArrayList<>();
        for (Entry e : rows) {
            SubjectRef region = q.isEmpty() ? notes.markers.region(player, e) : null;
            if (region == null) top.add(e);
            else in.computeIfAbsent(region, x -> new ArrayList<>()).add(e);
        }
        List<SubjectRef> path = new ArrayList<>();
        Entry at = selected == null ? null : k.store().player(player).entry(selected);
        while (open && at != null && !path.contains(at.subject) && path.size() < 16) {
            path.add(at.subject);
            SubjectRef up = notes.markers.region(player, at);
            at = up == null ? null : k.store().player(player).entry(up);
        }
        Map<SubjectRef, Boolean> listed = new TreeMap<>();
        Map<String, Integer> alike = new TreeMap<>();
        for (Entry e : notes.rows(player, Tab.PLACES, sees())) alike.merge(notes.rowName(e, names), 1, Integer::sum);
        for (Entry e : top) place(out, e, in, path, tallies, listed, alike, names, 0, below);
        // Regions that lie in each other, all of them: none is a top row, and none may go missing.
        for (Entry e : rows) {
            if (q.isEmpty() && !listed.containsKey(e.subject) && !under(e, listed)) place(out, e, in, path, tallies, listed, alike, names, 0, below);
        }
    }

    /** A landmark folded into a building is found by its own name too. */
    private boolean foldedMatch(List<SubjectRef> in, String q, FieldNotes.Names names) {
        for (SubjectRef r : in == null ? Collections.<SubjectRef>emptyList() : in) {
            if (notes.rowName(k.store().player(player).entry(r), names).toLowerCase(Locale.ROOT).indexOf(q) >= 0) return true;
        }
        return false;
    }

    /** A place's row, with where it is when another on the list has the same name: one Kweebec camp is much like the next. */
    private String placeName(Entry e, Map<String, Integer> alike, FieldNotes.Names names) {
        String name = notes.rowName(e, names);
        Map<String, Object> at = Markers.where(e);
        Integer n = alike.get(name);
        return at == null || n == null || n < 2 ? name : name + " (" + Math.round(Obj.num(at, "x", 0)) + ", " + Math.round(Obj.num(at, "z", 0)) + ")";
    }

    /** Some region above it is on the list, open or not. */
    private boolean under(Entry e, Map<SubjectRef, Boolean> listed) {
        SubjectRef at = e.subject;
        for (int i = 0; i < 16; i++) {
            Entry x = k.store().player(player).entry(at);
            at = x == null ? null : notes.markers.region(player, x);
            if (at == null) return false;
            if (listed.containsKey(at)) return true;
        }
        return false;
    }

    private void place(List<Row> out, Entry e, Map<SubjectRef, List<Entry>> in, List<SubjectRef> path, Map<String, Markers.Tally> tallies,
        Map<SubjectRef, Boolean> listed, Map<String, Integer> alike, FieldNotes.Names names, int depth, boolean below) {
        if (listed.put(e.subject, true) != null) return;
        List<Entry> inside = in.get(e.subject);
        Markers.Tally t = tallies.get(e.subject.text());
        boolean all = t != null && inside != null;
        Boolean marker = all ? Boolean.valueOf(t.all()) : Markers.where(e) == null ? null : Boolean.valueOf(notes.markers.shown(player, e));
        // A Proscenium place with places inside it is a site, to people: a camp with its houses, a mineshaft's pieces.
        String site = inside != null && Places.ours(e.subject) ? " (site)" : "";
        String standing = here.contains(e.subject) ? "  (you're here)" : "";
        // A zone above ground that has places below it too is on both lists: this row is for those below, and says so. Its
        // marker button would show or hide those above as well, so it's only on the other.
        boolean twice = below && !Places.underground(k.store().subject(e.subject));
        out.add(new Row((twice ? BELOW : "") + e.subject.text(), placeName(e, alike, names) + (twice ? ", underground" : "") + site
            + (inside == null ? "" : "  " + inside.size()) + rowExtra(e) + (twice ? "" : standing),
            e.subject.equals(selected) && path.contains(e.subject), depth, twice ? null : marker, all && !twice));
        if (inside == null || !path.contains(e.subject)) return;
        for (Entry x : inside) place(out, x, in, path, tallies, listed, alike, names, depth + 1, below);
    }

    private String label(Entry e, Map<SubjectRef, String> labels, FieldNotes.Names names) {
        String l = labels.get(e.subject);
        return l == null ? notes.rowName(e, names) : l;
    }

    /** The creatures the game gives one name ("Skeleton Archer", on patrol or not), each with how its id differs. */
    private Map<SubjectRef, String> apart(List<Entry> entries, FieldNotes.Names names) {
        Map<String, List<SubjectRef>> alike = new TreeMap<>();
        for (Entry e : entries) {
            if (e.identity == Identity.KNOWN) alike.computeIfAbsent(notes.rowName(e, names), x -> new ArrayList<>()).add(e.subject);
        }
        Map<SubjectRef, String> out = new TreeMap<>();
        for (Map.Entry<String, List<SubjectRef>> same : alike.entrySet()) {
            if (same.getValue().size() < 2) continue;
            List<String> plain = plainest(same.getValue());
            for (SubjectRef r : same.getValue()) out.put(r, same.getKey() + besides(plain, r));
        }
        return out;
    }

    /** The selected subject and the revealed sets above it, the selection last: the branches open in the tree. */
    private List<SubjectRef> path() {
        List<SubjectRef> out = new ArrayList<>();
        SubjectRef at = selected;
        while (at != null && !out.contains(at) && out.size() < 16) {
            out.add(0, at);
            at = notes.revealedParent(player, at);
        }
        return out;
    }

    /**
     * An open set's branch: its member sets (with progress, or ???) and its tunes, each indented; a member
     * on the open path opens in turn. Lines aren't rows: a verse's lines show on the right, in singing order.
     */
    private void tree(List<Row> rows, SubjectRef set, List<SubjectRef> path, FieldNotes.Names names, int depth) {
        Subject s = k.store().subject(set);
        if (s == null || s.set == null || depth > 8) return;
        for (SubjectRef m : k.members(s)) {
            if (m.kind() == Kind.LORE) continue;
            String label = notes.memberLabel(player, m, names);
            if (label == null) continue;
            rows.add(new Row(m.text(), label, m.equals(selected), depth));
            if (path.contains(m)) tree(rows, m, path, names, depth + 1);
        }
    }

    private String rowExtra(Entry e) {
        if (tab == Tab.COLLECTIONS) {
            hledjolf.knowitall.api.CollectionView c = k.collection(player, e.subject.text());
            String song = c == null ? null : notes.songProgress(player, k.store().subject(e.subject), c.totalRevealed);
            if (song != null) return ": " + notes.progress(player, e.subject);
            if (c != null) return (c.totalRevealed ? "  " + c.collected + "/" + c.total : "  " + c.collected) + (notes.completed(player, e.subject) ? ", complete" : "");
        }
        if (sees() && e.display != knowitall.model.Display.JOURNAL) return "  (" + e.display.text() + ")";
        return "";
    }

    /** A cell's tooltip line: how the player knows it. */
    private static String tooltip(Group g) {
        for (Entry e : g.entries) {
            Belief enc = e.belief("encountered");
            if (enc != null && enc.firstHand()) return "Seen yourself";
        }
        return "Heard of";
    }

    /** The right side; {@code group} is the selection's icon on Materials, else null. */
    private void detail(View v, Group group, FieldNotes.Names names, Icons icons) {
        if (ownGroup != null && tab == Tab.PLACES && notes.markers.ownGroups(player).contains(ownGroup)) {
            List<Entry> in = notes.markers.members(player, ownGroup, sees());
            v.heading = ownGroup.substring(Markers.GROUP.length());
            v.meta = "One of your groups";
            for (Entry e : in) {
                v.lines.add(notes.rowName(e, names));
                v.labels.add(0);
            }
            v.markers = in.isEmpty() ? null : Boolean.valueOf(allShown(in));
            return;
        }
        ownGroup = null;
        if (selected == null) {
            v.heading = tab.title;
            v.meta = tab == Tab.MATERIALS ? "Pick an icon, or search, to read what you know of it."
                : "Pick an entry to read what you know of it.";
            return;
        }
        Entry e = k.store().player(player).entry(selected);
        if (e == null || !FieldNotes.visible(e, sees())) {
            selected = null;
            detail(v, null, names, icons);
            return;
        }
        List<SubjectRef> refs = group == null ? new ArrayList<>(Collections.singletonList(selected)) : group.refs();
        if (group == null) refs.addAll(notes.foldedIn(player, selected));
        if (viewer == null && !selected.equals(lookedUp)) {
            // Looking one up is looking up what shares its icon.
            for (SubjectRef r : refs) {
                if (!r.equals(selected)) k.deed(player, r, Knowledge.LOOKED_UP);
            }
            lookedUp = selected;
        }
        FieldNotes.Page p = notes.page(player, refs, sees(), names, counts);
        v.counts = counts;
        for (SubjectRef r : refs) {
            v.canCount |= e.identity == Identity.KNOWN && (!k.knownYields(player, r.text()).isEmpty() || !k.knownSources(player, r.text()).isEmpty());
        }
        v.canCount &= notes.settings.bool(Settings.COUNTS_ON_INSPECT);
        v.counts &= v.canCount;
        v.heading = group == null ? p.title : group.label;
        v.meta = FieldNotes.capital(group == null && p.under != null ? p.under : meta(e, refs));
        v.canRename = group == null && e.identity == Identity.KNOWN && (notes.settings.bool(Settings.OWN_NAMES) || notes.ownName(e) != null);
        v.ownName = v.canRename ? notes.ownName(e) : null;
        v.lines.addAll(p.body);
        for (int i = 0; i < p.body.size(); i++) v.labels.add(p.label(i));
        Subject sub = k.store().subject(selected);
        if (selected.kind() == Kind.SET && e.identity == Identity.KNOWN && sub != null && !notes.nested(sub)) members(v, names, icons);
        v.canSing = k.songs() != null && song(sub) && k.songs().mayRecite(player, selected) == null;
        if (Markers.where(e) != null) {
            v.marker = notes.markers.shown(player, e);
            for (String g : Markers.own(e)) v.groups.add(g.substring(Markers.GROUP.length()));
        }
        if (selected.kind() == Kind.PLACE || selected.kind() == Kind.SET || selected.kind() == Kind.PEOPLE) {
            List<Entry> in = notes.markers.members(player, selected.text(), sees());
            if (!in.isEmpty()) v.markers = allShown(in);
        }
    }

    private boolean allShown(List<Entry> in) {
        for (Entry e : in) {
            if (!notes.markers.shown(player, e)) return false;
        }
        return true;
    }

    /** A line, or a set with lines somewhere under it. */
    private boolean song(Subject s) {
        if (s == null) return false;
        if (s.ref.kind() == Kind.LORE) return true;
        if (s.set == null) return false;
        for (SubjectRef l : k.leaves(s).keySet()) {
            if (l.kind() == Kind.LORE) return true;
        }
        return false;
    }

    private String meta(Entry e, List<SubjectRef> refs) {
        StringBuilder b = new StringBuilder();
        for (SubjectRef r : refs) {
            if (r.kind() != Kind.PLACE || b.length() == 0) b.append(b.length() == 0 ? "" : " and ").append(kind(r));
        }
        if (e.identity == Identity.UNIDENTIFIED) b.append(", unidentified");
        return b.toString();
    }

    /** What a thing is, in a player's words: a set is a verse, a song or a collection; a piece of lore is a line. */
    private String kind(SubjectRef r) {
        if (r.kind() == Kind.LORE) return "line";
        if (r.kind() != Kind.SET) return r.kind().text();
        Subject s = k.store().subject(r);
        String own = s == null || s.set == null ? "" : Obj.str(s.set, "kind", "");
        if (!own.isEmpty()) return own;
        for (SubjectRef m : s == null || s.set == null ? Collections.<SubjectRef>emptyList() : k.members(s)) {
            Subject ms = m.kind() == Kind.SET ? k.store().subject(m) : null;
            if (ms != null && ms.set != null && Obj.str(ms.set, "kind", "").equals("verse")) return "song";
        }
        return "collection";
    }

    /** A collection's members as cells: collected, then known but not collected (greyed), then ??? cells. */
    private void members(View v, FieldNotes.Names names, Icons icons) {
        Subject set = k.store().subject(selected);
        if (set == null || set.set == null) return;
        hledjolf.knowitall.api.CollectionView c = k.collection(player, selected.text());
        if (c == null) return;
        List<Cell> got = new ArrayList<>();
        List<Cell> known = new ArrayList<>();
        int unknown = 0;
        for (SubjectRef m : k.members(set)) {
            Entry e = k.store().player(player).entry(m);
            if (e == null) continue;
            if (e.identity != Identity.KNOWN) {
                unknown++;
                continue;
            }
            boolean has = k.isCollected(player, set, m);
            Cell cell = new Cell(m.text(), icons.itemFor(m), notes.name(m, names), has ? "Collected" : "Not yet collected", !has, false, false);
            (has ? got : known).add(cell);
        }
        if (!notes.settings.bool(Settings.UNKNOWN_MEMBERS)) unknown = 0;
        else if (c.totalRevealed) unknown = Math.max(unknown, c.total - got.size() - known.size());
        v.members.addAll(got);
        v.members.addAll(known);
        for (int i = 0; i < unknown && v.members.size() < MAX_CELLS; i++) {
            v.members.add(new Cell(null, null, "???", "Not yet found", true, true, false));
        }
        v.membersTitle = c.totalRevealed ? got.size() + " of " + c.total + " collected" : got.size() + " collected";
    }
}
