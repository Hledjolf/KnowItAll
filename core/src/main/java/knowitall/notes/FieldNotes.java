package knowitall.notes;

import hledjolf.knowitall.api.KnownSource;
import hledjolf.knowitall.api.Result;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import knowitall.engine.Auras;
import knowitall.engine.Knowledge;
import knowitall.engine.NameHistory;
import knowitall.engine.Places;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.json.Json;
import knowitall.json.Obj;
import knowitall.lore.Songs;
import knowitall.model.Belief;
import knowitall.model.Counter;
import knowitall.model.Display;
import knowitall.model.Entry;
import knowitall.model.Forgotten;
import knowitall.model.Identity;
import knowitall.model.NameEntry;
import knowitall.model.SourceType;
import knowitall.model.Subject;
import knowitall.model.SubjectStatus;
import knowitall.settings.Setting;
import knowitall.settings.Settings;

/**
 * Field Notes as text (FIELD-NOTES-UI.md; MODEL.md §1: view models and command parsing are core): the tab summary,
 * a tab's rows with search over known names only, the Inspect page, and {@code /fieldnotes} with its operator
 * commands (CONTRACT.md §3.3). The adapter draws what this returns: chat lines, or a title-and-body page. The full
 * Field Notes screen will be built from the same rows.
 *
 * <p>The display rule (decision 2): a non-operator never sees an {@code implicit} or {@code op-only} entry, here or
 * anywhere.
 */
public final class FieldNotes {
    /** Rows shown per list before "and N more". */
    public static final int LIST_LIMIT = 20;

    /** Display names, by language key where there is one; the adapter resolves them. */
    public interface Names {
        String name(SubjectRef ref, String namesKey);

        /** The name of the player or creature a source's id is, or null when the adapter can't tell (they've left). */
        default String person(String id) {
            return null;
        }

        /** What to call a world a place is in, when it isn't the one the player's notes are of; else null. */
        default String world(String world) {
            return null;
        }
    }

    /** Who's asking, and the game's players. */
    public interface Env {
        /** The player's id, or null for the console. */
        String actor();

        boolean operator();

        /** A player id from a name or id the operator typed, or null when there's no such player. */
        String playerId(String nameOrId);

        Names names();

        /** The place a player stands in, the smallest, or null. */
        default SubjectRef here(String player) {
            return null;
        }

        /** The nearest place to a player that they haven't been to, as a subject of their world's notes; or null. */
        default SubjectRef nearestUnfound(String player) {
            return null;
        }
    }

    /** A page to show: a title and its lines. */
    public static final class Page {
        public final String title;
        /** Under the title, when the title is the player's own name for it: what it's called (CONTRACT.md §12.7). Else null. */
        public String under;
        public final List<String> body;
        private final List<Integer> labels;

        public Page(String title, List<String> body) {
            this(title, body, null);
        }

        private Page(String title, List<String> body, List<Integer> labels) {
            this.title = title;
            this.body = body;
            this.labels = labels;
        }

        /** How many of a line's first characters are its label ("Health:"), which the screen sets in bold; 0 for none. */
        public int label(int line) {
            return labels == null ? 0 : labels.get(line);
        }
    }

    /** A page's lines as they're written. */
    private static final class Body {
        final List<String> lines = new ArrayList<>();
        final List<Integer> labels = new ArrayList<>();

        void add(String line) {
            add("", line);
        }

        void add(String label, String rest) {
            lines.add(label + rest);
            labels.add(label.length());
        }

        Page page(String title) {
            return new Page(title, lines, labels);
        }
    }

    /** What a command gives back: chat lines, and whether the adapter should run Inspect on the player's target. */
    public static final class Reply {
        public final List<String> lines = new ArrayList<>();
        public boolean look;
        /** Open the Field Notes screen. */
        public boolean open;
        public boolean refused;
        /** Recite this set or line, the actor singing (LORE-AND-SONGS.md §5, {@code /fieldnotes sing}). */
        public SubjectRef sing;
        /** Give this book to this player, as an item ({@code /fieldnotes op givebook}). */
        public SubjectRef giveBook;
        public String giveTo;
        /** An operator changed a setting: the adapter saves the settings. */
        public boolean settingsChanged;
    }

    /** What a tune's row starts with. Letters, not a note sign: the game's font has none, and shows "?" instead. */
    public static final String TUNE = "Tune: ";

    /** The tabs (FIELD-NOTES-UI.md, "Tabs"), in order. */
    public enum Tab {
        COLLECTIONS("Collections"),
        MATERIALS("Materials"),
        CREATURES("Creatures"),
        PEOPLES("Peoples"),
        PLACES("Places"),
        RUMOURS("Rumours");

        public final String title;

        Tab(String title) {
            this.title = title;
        }

        public static Tab of(String text) {
            String t = text.toLowerCase(Locale.ROOT);
            for (Tab x : values()) {
                String n = x.title.toLowerCase(Locale.ROOT);
                if (n.equals(t) || (t.length() >= 3 && n.startsWith(t))) return x;
            }
            if (t.equals("people")) return PEOPLES;
            return null;
        }
    }

    /** Facts that are bookkeeping, never shown as lines of their own. */
    static boolean hiddenFact(String fact) {
        return fact.startsWith("source:") || fact.equals("revealed") || fact.equals("totalRevealed") || fact.equals("heard") || fact.equals("known")
            || fact.equals(Auras.WHY) || fact.equals(knowitall.sidecar.Sidecars.COMPLETED) || NameHistory.bookkeeping(fact);
    }

    private final Knowledge k;

    /** What's marked on players' maps. */
    public final Markers markers;

    /** The notices players get of what they learn. */
    public final Toasts toasts;

    /** This world's operator settings (OPERATOR-SETTINGS.md). After changing them, {@link #applySettings()}. */
    public final Settings settings = new Settings();

    /** The names each player has played under here, kept with the world's notes for the Operators tab. */
    public final PlayerNames players = new PlayerNames();

    public FieldNotes(Knowledge k) {
        this.k = k;
        this.markers = new Markers(k, this);
        this.toasts = new Toasts(k, this);
    }

    /** Puts the settings into what keeps its own copy: how songs are learned, notices, recognition, reveals. */
    public void applySettings() {
        Songs s = k.songs();
        if (s != null) {
            s.hearingsToLearn = settings.isSet(Settings.HEARINGS_TO_LEARN) ? Integer.valueOf(settings.integer(Settings.HEARINGS_TO_LEARN)) : null;
            s.firstWords = settings.isSet(Settings.FIRST_WORDS) ? Integer.valueOf(settings.integer(Settings.FIRST_WORDS)) : null;
            s.trustedBooksAtOnce = settings.isSet(Settings.TRUSTED_BOOKS) ? Boolean.valueOf(settings.bool(Settings.TRUSTED_BOOKS)) : null;
        }
        if (books != null) {
            books.recognition = settings.bool(Settings.RECOGNITION);
            books.recognitionCommands = settings.bool(Settings.RECOGNITION_COMMANDS);
            books.randomLean = settings.text(Settings.RANDOM_LEAN);
            books.unknownWeight = settings.integer(Settings.UNKNOWN_WEIGHT);
        }
        if (teachers != null) teachers.on = settings.bool(Settings.WORLD_TEACHES);
        toasts.on = settings.bool(Settings.TOASTS);
        toasts.gap = settings.integer(Settings.TOAST_SECONDS) * 1000L;
        k.unknownMembers = settings.bool(Settings.UNKNOWN_MEMBERS);
        k.easyMode(settings.bool(Settings.EASY_MODE));
    }

    // ------------------------------------------------------------------ rows

    public static boolean visible(Entry e, boolean operator) {
        return operator || e.display == Display.JOURNAL;
    }

    /** The tab an entry belongs on, or null (a set not yet revealed). */
    public static Tab tab(Entry e) {
        // Something they saw happen, and wonder about.
        if (e.subject.kind() == Kind.LORE && e.identity == Identity.UNIDENTIFIED && Auras.HINT.equals(e.hint)) return Tab.RUMOURS;
        // Lines and tunes live in their collection's tree, never as rows of their own.
        if (e.subject.kind() == Kind.LORE || e.subject.kind() == Kind.TUNE) return null;
        if (e.identity == Identity.UNIDENTIFIED) return Tab.RUMOURS;
        if (e.subject.kind() == Kind.SET) {
            Belief r = e.belief("revealed");
            return r != null && Boolean.TRUE.equals(r.value()) ? Tab.COLLECTIONS : null;
        }
        if (onlyUntrusted(e)) return Tab.RUMOURS;
        switch (e.subject.kind()) {
            case ITEM:
            case BLOCK:
            case BOOK:
                return Tab.MATERIALS;
            case CREATURE:
                // A people's kinds are listed under their people (FIELD-NOTES-UI.md, "Creatures and Peoples").
                return people(e) != null ? Tab.PEOPLES : Tab.CREATURES;
            case PEOPLE:
                return Tab.PEOPLES;
            case PLACE:
                return Tab.PLACES;
            default:
                return Tab.RUMOURS;
        }
    }

    /** The people a creature is one of, as far as the player knows, or null. */
    public static SubjectRef people(Entry e) {
        if (e.subject.kind() != Kind.CREATURE) return null;
        Belief b = e.belief(Knowledge.MEMBER_OF);
        SubjectRef p = b == null || !(b.value() instanceof String) ? null : SubjectRef.parse((String) b.value());
        return p != null && p.kind() == Kind.PEOPLE ? p : null;
    }

    /** Every source of every belief is untrusted and second-hand: a rumour. */
    static boolean onlyUntrusted(Entry e) {
        boolean any = false;
        for (Belief b : e.beliefs().values()) {
            for (Belief.Said s : b.said()) {
                if (s.source.type == SourceType.EXPERIENCE || !"untrusted".equals(s.source.trust)) return false;
                any = true;
            }
        }
        return any;
    }

    /** The name a player sees for an entry: a ??? row shows only its hint. */
    public String rowName(Entry e, Names names) {
        if (e.identity == Identity.UNIDENTIFIED) {
            Map<String, Object> told = told(e.player, e.subject);
            if (told != null) return told.get("name") + " (not yet found)";
            String hint = e.hint == null ? "" : languageKey(e.hint) || Places.ours(e.subject) ? text(e.hint, names) : names.name(null, e.hint);
            return "??? " + hint + (Places.ours(e.subject) && Markers.where(e) == null ? ", somewhere" : "");
        }
        // What it's called first, and the player's own name for it after: "Kweebec Camp, which you call Bear Rock".
        String own = k.nameHistory().custom(e.player, e.subject);
        return own == null ? itsName(e, names) : itsName(e, names) + ", which you call " + own;
    }

    /** What a player's own name for something is shown first over, else null. */
    String ownName(Entry e) {
        return e == null || e.identity != Identity.KNOWN ? null : k.nameHistory().custom(e.player, e.subject);
    }

    /** What it's called, as the player knows it, apart from a name of their own: the name they know best, which may be an old one. */
    String itsName(Entry e, Names names) {
        NameEntry best = k.nameHistory().best(e.player, e.subject);
        // A name they were told leads over what a place is described as, never over a name it was given (PLACES-CLUSTER2.md 2a).
        Map<String, Object> told = e.subject.kind() == Kind.PLACE ? told(e.player, e.subject) : null;
        if (told != null && (best == null || Places.generic(best))) return String.valueOf(told.get("name"));
        if (best != null) return nameText(best.name, names);
        // A place is what the player knows it as, which may be an old name (before name histories).
        Belief named = e.subject.kind() == Kind.PLACE ? e.belief("named") : null;
        if (named != null && named.value() instanceof String && !languageKey((String) named.value())) return (String) named.value();
        return name(e.subject, names);
    }

    /**
     * The API's {@code knownName}, in words: the player's own name for it, else the newest of its names they know. Null
     * when they don't know it, know it as a ???, or know none of its names.
     */
    public String knownName(String player, SubjectRef ref, Names names) {
        Entry e = k.store().player(player).entry(ref);
        if (e == null || e.identity != Identity.KNOWN) return null;
        String own = k.nameHistory().custom(player, ref);
        if (own != null) return own;
        NameEntry best = k.nameHistory().best(player, ref);
        return best == null ? null : nameText(best.name, names);
    }

    /** A name's words: text as it is; a keyed name in the server's language, with its arguments put in. */
    static String nameText(Object name, Names names) {
        if (name instanceof String) return (String) name;
        Map<String, Object> m = Obj.map(name);
        if (m == null) return "";
        String t = names.name(null, Obj.str(m, "key", ""));
        Map<String, Object> args = Obj.map(m, "args");
        if (args != null) {
            for (Map.Entry<String, Object> a : args.entrySet()) {
                Object v = a.getValue();
                String said = v instanceof Double && (Double) v == Math.rint((Double) v) ? String.valueOf(((Double) v).longValue()) : String.valueOf(v);
                t = t.replace("{" + a.getKey() + "}", said);
            }
        }
        return t;
    }

    /**
     * What else a player knows something by (CONTRACT.md §12.7), under the name it's shown by: its other names now, its
     * former ones and why they changed, and what its name refers to. Only names they know.
     */
    private void nameLines(String player, SubjectRef ref, List<String> shown, boolean operator, Body body, Names names) {
        List<NameHistory.Known> known = k.nameHistory().known(player, ref);
        if (known.isEmpty()) return;
        List<String> also = new ArrayList<>();
        List<String> former = new ArrayList<>();
        Set<SubjectRef> refers = new LinkedHashSet<>();
        boolean named = told(player, ref) != null;
        for (NameHistory.Known n : known) named |= n.current && !Places.generic(n.entry);
        for (int i = known.size() - 1; i >= 0; i--) {
            NameHistory.Known n = known.get(i);
            // What a place is described as isn't history ("Formerly"), and goes once it has a name (PLACES-CLUSTER2.md 2).
            if (Places.generic(n.entry) && (!n.current || named)) continue;
            String t = nameText(n.entry.name, names);
            if (n.current) {
                for (String r : n.entry.refersTo) refers.add(SubjectRef.parse(r));
                if (!said(shown, t) && !also.contains(t)) also.add(t);
            } else if (!said(shown, t)) {
                String why = n.entry.why == null ? "" : NameEntry.WHYS.contains(n.entry.why) ? ", until it was " + n.entry.why : ", " + names.name(null, n.entry.why);
                if (!former.contains(t + why)) former.add(t + why);
            }
        }
        if (!also.isEmpty()) body.add("Also called:", " " + join(also));
        if (!former.isEmpty()) body.add("Formerly:", " " + String.join("; ", former));
        List<String> see = new ArrayList<>();
        for (SubjectRef r : refers) {
            Entry e = r == null || r.equals(ref) ? null : k.store().player(player).entry(r);
            if (e != null && e.identity == Identity.KNOWN && visible(e, operator)) see.add(rowName(e, names));
        }
        if (!see.isEmpty()) body.add("See also:", " " + join(see));
    }

    private static boolean said(List<String> shown, String t) {
        for (String x : shown) {
            if (x != null && x.equalsIgnoreCase(t)) return true;
        }
        return false;
    }

    /** Every name a subject has had, for operators: id, words, source and writer, and how it ended. */
    private static String nameHistoryText(Subject s, Names names) {
        List<String> out = new ArrayList<>();
        for (NameEntry n : s.nameHistory()) {
            StringBuilder b = new StringBuilder(n.id).append(" \"").append(nameText(n.name, names)).append("\" (").append(n.source).append(" by ").append(n.by);
            if (n.until != null || n.supersededBy != null) {
                b.append("; ended").append(n.why == null ? "" : ", " + n.why).append(n.supersededBy == null ? "" : ", by " + n.supersededBy);
            } else {
                b.append("; current");
            }
            if (!n.refersTo.isEmpty()) b.append("; refers to ").append(join(n.refersTo));
            out.add(b.append(')').toString());
        }
        return String.join(", ", out);
    }

    /** A language key's text; anything else is text already. */
    private static String text(String keyOrText, Names names) {
        return languageKey(keyOrText) ? names.name(null, keyOrText) : keyOrText;
    }

    /**
     * The building a landmark's row is folded into (CONTRACT.md §12.4: one row for both), or null: it lies in one of
     * Proscenium's places, which the player knows too.
     */
    SubjectRef foldedInto(String player, Entry e) {
        if (e.subject.kind() != Kind.PLACE || Places.ours(e.subject) || e.identity != Identity.KNOWN) return null;
        SubjectRef in = markers.region(player, e);
        return in != null && Places.ours(in) ? in : null;
    }

    /** The landmarks folded into a place's row, in the order learned. */
    List<SubjectRef> foldedIn(String player, SubjectRef place) {
        List<SubjectRef> in = Places.ours(place) ? folded(player).get(place) : null;
        return in == null ? new ArrayList<>() : in;
    }

    /** Every building with landmarks folded into its row, and which. */
    Map<SubjectRef, List<SubjectRef>> folded(String player) {
        List<Entry> in = new ArrayList<>();
        for (Entry e : k.store().player(player).entries().values()) {
            if (foldedInto(player, e) != null) in.add(e);
        }
        Collections.sort(in, AS_LEARNED);
        Map<SubjectRef, List<SubjectRef>> out = new LinkedHashMap<>();
        for (Entry e : in) out.computeIfAbsent(foldedInto(player, e), x -> new ArrayList<>()).add(e.subject);
        return out;
    }

    String name(SubjectRef ref, Names names) {
        Subject s = k.store().subject(ref);
        if (s != null && Places.ours(ref) && s.fact(Places.NAME) instanceof String) return (String) s.fact(Places.NAME); // its id is for nobody to read
        String n = names.name(ref, s == null ? null : s.names);
        return n == null || n.isEmpty() ? ref.id() : n;
    }

    /** A player's entries on one tab, oldest first (the order learned). */
    public List<Entry> rows(String player, Tab tab, boolean operator) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : k.store().player(player).entries().values()) {
            if (!visible(e, operator) || tab(e) != tab) continue;
            // Gone from the game, or never a place: kept, and not shown (CATALOGUE-AND-VISIBILITY.md §2).
            Subject s = k.store().subject(e.subject);
            if (s != null && s.status() != SubjectStatus.PRESENT) continue;
            // A set inside a set the player has revealed shows in that set's tree, not as a row of its own.
            if (tab == Tab.COLLECTIONS && revealedParent(player, e.subject) != null) continue;
            if (tab == Tab.PLACES && foldedInto(player, e) != null) continue; // its building's row stands for both
            out.add(e);
        }
        Collections.sort(out, AS_LEARNED);
        return out;
    }

    /** In the order first learned. */
    static final java.util.Comparator<Entry> AS_LEARNED = (a, b) -> {
        long ta = a.firstLearned == null ? 0 : a.firstLearned.wall;
        long tb = b.firstLearned == null ? 0 : b.firstLearned.wall;
        return ta != tb ? Long.compare(ta, tb) : a.subject.compareTo(b.subject);
    };

    /** Whether the player has revealed a set. */
    public boolean revealed(String player, SubjectRef set) {
        Entry e = k.store().player(player).entry(set);
        Belief b = e == null ? null : e.belief("revealed");
        return b != null && Boolean.TRUE.equals(b.value());
    }

    /** The first set holding this one that the player has revealed, or null. */
    public SubjectRef revealedParent(String player, SubjectRef ref) {
        for (Subject p : k.parents(ref)) {
            if (revealed(player, p.ref)) return p.ref;
        }
        return null;
    }

    /** A set's progress as a player sees it: "7 of 19", or "2 found" when they don't know the size; a song's in its own words. */
    public String progress(String player, SubjectRef set) {
        hledjolf.knowitall.api.CollectionView c = k.collection(player, set.text());
        if (c == null) return "";
        String song = songProgress(player, k.store().subject(set), c.totalRevealed);
        return (song != null ? song : c.totalRevealed ? c.collected + " of " + c.total : c.collected + " found") + (completed(player, set) ? ", complete" : "");
    }

    /**
     * How much of a song a player knows, as a singer would say it: "1 verse of 3, 7 lines of 14", a verse's "4 lines of
     * 4", a songbook's "1 song of 7, 25 lines of 120" (playtest 2026-12-03: "The verse 4 of 4" reads as the fourth
     * verse). Null for a set with no lines in it.
     */
    String songProgress(String player, Subject set, boolean sizeKnown) {
        if (set == null || set.set == null || k.songs() == null) return null;
        int lines = 0;
        int known = 0;
        boolean noTune = false;
        for (SubjectRef l : k.leaves(set).keySet()) {
            if (l.kind() == Kind.LORE) {
                lines++;
                if (k.songs().knows(player, l)) known++;
            }
        }
        if (lines == 0) return null;
        int verses = 0;
        int wholeVerses = 0;
        int songs = 0;
        int wholeSongs = 0;
        for (SubjectRef m : k.members(set)) {
            if (m.kind() == Kind.TUNE) noTune |= !k.songs().knows(player, m);
            Subject s = m.kind() == Kind.SET ? k.store().subject(m) : null;
            if (s == null || s.set == null) continue;
            String kind = Obj.str(s.set, "kind", "");
            boolean whole = k.isComplete(player, s);
            if (kind.equals("verse")) {
                verses++;
                if (whole) wholeVerses++;
            } else if (!kind.equals("refrain")) {
                songs++;
                if (whole) wholeSongs++;
            }
        }
        StringBuilder b = new StringBuilder();
        if (songs > 0) b.append(of(wholeSongs, songs, "song", sizeKnown)).append(", ");
        if (verses > 0) b.append(of(wholeVerses, verses, "verse", sizeKnown)).append(", ");
        b.append(of(known, lines, "line", sizeKnown));
        if (known == lines && noTune) b.append(", but not the tune");
        return b.toString();
    }

    private static String of(int have, int all, String what, boolean sizeKnown) {
        return have + " " + what + (have == 1 ? "" : "s") + (sizeKnown ? " of " + all : "");
    }

    /** Whether the player has completed a set: Field Notes always marks it. */
    public boolean completed(String player, SubjectRef set) {
        Entry e = k.store().player(player).entry(set);
        Belief b = e == null ? null : e.belief(knowitall.sidecar.Sidecars.COMPLETED);
        return b != null && Boolean.TRUE.equals(b.value());
    }

    /**
     * What a player reads in a book: its own words, or else the lines it teaches, or else what it's about. Reading
     * itself is {@code Sidecars.readBook}.
     */
    public Page bookPage(SubjectRef ref, Names names) {
        return bookPage(ref, names, false);
    }

    /** The same, for a reader who knew all of it already ({@code Sidecars.knowsAll}, asked before the read). */
    public Page bookPage(SubjectRef ref, Names names, boolean knewAll) {
        return bookPage(ref, names, knewAll, null);
    }

    /** The same, of a random scrap that holds this draw. */
    public Page bookPage(SubjectRef ref, Names names, boolean knewAll, List<SubjectRef> drawn) {
        List<String> body = new ArrayList<>();
        knowitall.sidecar.Sidecars.Book b = books == null ? null : books.books.get(ref.text());
        if (b == null) {
            body.add("The pages are blank.");
            return new Page(name(ref, names), body);
        }
        if (b.text != null) {
            body.add(names.name(null, b.text));
        } else {
            List<String> about = new ArrayList<>();
            String notes = null;
            for (Map<String, Object> t : books.teachings(b, drawn)) {
                SubjectRef r = SubjectRef.parse(Obj.str(t, "subject"));
                Subject s = r == null ? null : k.store().subject(r);
                if (s == null) continue;
                if (r.kind() == Kind.TUNE) {
                    notes = name(r, names);
                    continue;
                }
                Object text = r.kind() == Kind.LORE ? s.fact("text") : null;
                if (text instanceof String) body.add(names.name(null, (String) text));
                else if (!about.contains(name(r, names))) about.add(name(r, names));
            }
            if (!about.isEmpty()) body.add("It tells of " + join(about) + ".");
            if (notes != null) body.add(body.isEmpty() ? "The tune of \"" + notes + "\", written out in notes." : "The notes are written over the words, so you have the tune too.");
        }
        body.add("");
        body.add(knewAll ? "You know all of this already." : "You copy it into your Field Notes.");
        return new Page(name(ref, names), body);
    }

    private knowitall.sidecar.Sidecars books;
    private knowitall.lore.Teachers teachers;

    /** What the world teaches by itself, for its setting. */
    public void teachers(knowitall.lore.Teachers t) {
        teachers = t;
    }

    /** Who or what a source's id is, in words: a person, or something in the world that teaches; null when it can't be told. */
    private String whoText(String id, Names names) {
        if (id == null) return null;
        if (!id.startsWith(knowitall.sidecar.Teacher.SOURCE)) return names.person(id);
        knowitall.sidecar.Teacher t = books == null ? null : books.teachers.get(id.substring(knowitall.sidecar.Teacher.SOURCE.length()));
        return t == null || t.names == null ? null : names.name(null, t.names);
    }

    /** The mods' books and the recognition setting. */
    public void sidecars(knowitall.sidecar.Sidecars s) {
        books = s;
    }

    /** Every book the mods declare, by reference. */
    public List<String> bookIds() {
        return books == null ? Collections.<String>emptyList() : new ArrayList<>(books.books.keySet());
    }

    /**
     * What a player sees of one member of a set, as a tree row: a line in full, its first words, or ???; a tune as a
     * row that says so; a nested set by name with its progress; anything else by its row name. Null when the player has no entry
     * for it (an unrevealed member stays hidden).
     */
    public String memberLabel(String player, SubjectRef m, Names names) {
        Entry e = k.store().player(player).entry(m);
        Subject s = k.store().subject(m);
        if (m.kind() == Kind.SET && s != null && s.set != null) {
            if (revealed(player, m)) return name(m, names) + ": " + progress(player, m);
            return e == null ? null : "???";
        }
        if (e == null) return null;
        if (m.kind() == Kind.TUNE) {
            if (e.identity != Identity.KNOWN) return TUNE + "???";
            boolean known = k.songs() != null && k.songs().knows(player, m);
            return TUNE + name(m, names) + (known ? "" : " (not learned yet)");
        }
        if (m.kind() == Kind.LORE) {
            String shown = k.songs() == null ? null : k.songs().shown(player, m, key -> names.name(null, key));
            return shown == null ? "???" : shown;
        }
        return rowName(e, names);
    }

    /** A set's members as tree rows, in singing order for a verse (repeats kept). */
    public List<String> memberLines(String player, Subject set, Names names) {
        List<String> out = new ArrayList<>();
        for (SubjectRef m : k.ordered(set)) {
            String l = memberLabel(player, m, names);
            if (l != null) out.add(l + taughtIn(player, m, names));
        }
        return out;
    }

    /** " (Ferans, howling)" after a line the world itself taught them; nothing for any other. */
    private String taughtIn(String player, SubjectRef line, Names names) {
        Entry e = line.kind() == Kind.LORE && k.songs() != null && k.songs().knows(player, line) ? k.store().player(player).entry(line) : null;
        if (e == null) return "";
        for (Belief.Said s : e.belief("known").said()) {
            String who = s.source.id != null && s.source.id.startsWith(knowitall.sidecar.Teacher.SOURCE) ? whoText(s.source.id, names) : null;
            if (who != null) return " (" + who + ")";
        }
        return "";
    }

    /** The revealed set (or known line) a player means by typed words: a name, a name and a verse number, or an id. */
    public SubjectRef singTarget(String player, String words, Names names) {
        String want = knowitall.lore.Songs.normalize(words);
        if (want.isEmpty()) return null;
        SubjectRef ref = SubjectRef.parse(words.trim());
        if (ref != null && k.store().subject(ref) != null) return ref;
        SubjectRef best = null;
        for (Entry e : k.store().player(player).entries().values()) {
            if (e.subject.kind() != Kind.SET || !revealed(player, e.subject)) continue;
            String n = knowitall.lore.Songs.normalize(name(e.subject, names));
            if (n.equals(want)) return e.subject;
            if (best == null && n.startsWith(want)) best = e.subject;
        }
        if (best != null) return best;
        // "silent night 2": the second verse of the carol.
        int sp = want.lastIndexOf(' ');
        if (sp > 0) {
            String last = want.substring(sp + 1);
            SubjectRef whole = singTarget(player, want.substring(0, sp), names);
            Subject ws = whole == null ? null : k.store().subject(whole);
            if (ws != null && ws.set != null) {
                int n = -1;
                try {
                    n = Integer.parseInt(last);
                } catch (NumberFormatException e) {
                    n = -1;
                }
                int i = 0;
                for (SubjectRef m : k.ordered(ws)) {
                    Subject ms = k.store().subject(m);
                    if (ms == null || ms.set == null) continue;
                    boolean refrain = "refrain".equals(knowitall.json.Obj.str(ms.set, "kind", ""));
                    if (last.equals("refrain") && refrain) return m;
                    if (!refrain && ++i == n) return m;
                }
            }
        }
        return null;
    }

    /** "Field Notes: Materials 12, Creatures 3": only tabs the player has something on. */
    public List<String> summary(String player, boolean operator, String whose) {
        List<String> out = new ArrayList<>();
        StringBuilder b = new StringBuilder(whose == null ? "Field Notes:" : "Field Notes of " + whose + ":");
        int shown = 0;
        for (Tab t : Tab.values()) {
            int n = rows(player, t, operator).size();
            if (n == 0) continue;
            b.append(shown++ == 0 ? " " : ", ").append(t.title).append(' ').append(n);
        }
        if (shown == 0) b.append(" nothing yet. Look around, gather and fight; what you learn is written here.");
        out.add(b.toString());
        if (shown > 0) out.add("/fieldnotes list <tab> [search] to read a tab here; /fieldnotes to open the notes.");
        return out;
    }

    /** One tab's rows as lines, trimmed by a search over the names the player sees. */
    public List<String> list(String player, Tab tab, String search, boolean operator, Names names) {
        List<String> out = new ArrayList<>();
        String q = search == null ? "" : search.toLowerCase(Locale.ROOT);
        List<String> rows = new ArrayList<>();
        for (Entry e : rows(player, tab, operator)) {
            String n = rowName(e, names);
            if (!q.isEmpty() && n.toLowerCase(Locale.ROOT).indexOf(q) < 0 && !knownAs(player, e, q, names)) continue;
            String extra = "";
            if (tab == Tab.COLLECTIONS) extra = " (" + progress(player, e.subject) + ")";
            if (operator && e.display != Display.JOURNAL) extra += " (" + e.display.text() + ")";
            if (operator && e.identity == Identity.UNIDENTIFIED) extra += " (is " + e.subject.text() + ")";
            rows.add(n + extra);
        }
        if (rows.isEmpty()) {
            out.add(q.isEmpty() ? tab.title + ": nothing yet." : tab.title + ": nothing you know matches \"" + search + "\".");
            return out;
        }
        out.add(tab.title + " (" + rows.size() + "):");
        for (int i = 0; i < rows.size() && i < LIST_LIMIT; i++) out.add("  " + rows.get(i));
        if (rows.size() > LIST_LIMIT) out.add("  ... and " + (rows.size() - LIST_LIMIT) + " more; add a search word to narrow it.");
        return out;
    }

    /** Whether any name the player knows a thing by has these letters in it. */
    private boolean knownAs(String player, Entry e, String lower, Names names) {
        if (e.identity != Identity.KNOWN) return false;
        for (NameHistory.Known n : k.nameHistory().known(player, e.subject)) {
            if (nameText(n.entry.name, names).toLowerCase(Locale.ROOT).indexOf(lower) >= 0) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ Inspect

    /**
     * Inspect (FIELD-NOTES-UI.md, "Small surfaces"): what the player knows about the thing they're looking at.
     * Looking at it is seeing it, so it's first marked {@code encountered}, first-hand. Operators also see the truth.
     */
    public Page look(String player, SubjectRef ref, boolean operator, Names names) {
        Subject s = k.store().subject(ref);
        if (s != null && s.status() == SubjectStatus.PRESENT && s.display == Display.JOURNAL
            && (ref.kind() == Kind.BLOCK || ref.kind() == Kind.CREATURE || ref.kind() == Kind.ITEM)) {
            k.importFact(player, ref, "encountered", true, new knowitall.model.Source(SourceType.EXPERIENCE, null, "trusted", k.now()));
        }
        return page(player, ref, operator, names);
    }

    /**
     * What the player knows about one subject, as a page; changes nothing. A ??? entry shows only its hint to a
     * non-operator, never the true subject behind it.
     */
    public Page page(String player, SubjectRef ref, boolean operator, Names names) {
        return page(player, ref, operator, names, true);
    }

    /** {@code counts}: how often things drop as counts and estimates (Inspect), else in words (the screen). */
    public Page page(String player, SubjectRef ref, boolean operator, Names names, boolean counts) {
        return page(player, Collections.singletonList(ref), operator, names, counts);
    }

    /**
     * One page for things the player can't tell apart (a block and its item, {@link NotesWindow}): each fact once, as
     * the player knows it best, then everything they give and everywhere they come from. The first names the page; the
     * others must be ones the player knows and may see.
     */
    public Page page(String player, List<SubjectRef> refs, boolean operator, Names names, boolean counts) {
        SubjectRef ref = refs.get(0);
        Subject s = k.store().subject(ref);
        boolean truth = operator; // an operator's window can show the page as the player sees it instead (NotesWindow)
        counts &= settings.bool(Settings.COUNTS_ON_INSPECT);
        if (s == null || s.status() != SubjectStatus.PRESENT) {
            List<String> body = new ArrayList<>();
            body.add("Nothing in your notes, and nothing anyone could know: it isn't part of this world's catalogue.");
            if (truth) body.add(OPERATORS + " " + ref.text() + (s == null ? " has no subject." : " is " + s.status().text() + "."));
            return new Page(ref.id(), body);
        }
        Entry e = k.store().player(player).entry(ref);
        Body body = new Body();
        String title = name(ref, names);
        String under = null;
        if (e == null || !visible(e, operator)) {
            body.add("Nothing in your notes about this yet.");
        } else if (ref.kind() == Kind.LORE || ref.kind() == Kind.TUNE) {
            String l = memberLabel(player, ref, names);
            title = l == null ? "???" : l;
            if (ref.kind() == Kind.LORE && k.songs() != null) {
                if (k.songs().knows(player, ref)) body.add("You know this line by heart.");
                else if (k.songs().partlyKnown(player, ref)) body.add("You've heard it once or twice; you have only the first words.");
                else if (Auras.HINT.equals(e.hint)) body.add("You've seen it happen, and don't know why. See it again, or find somebody who knows.");
                else body.add("A line you haven't heard yet.");
            } else if (ref.kind() == Kind.TUNE && k.songs() != null) {
                body.add(tuneText(player, e, names));
            }
        } else if (e.identity == Identity.UNIDENTIFIED && !operator) {
            title = rowName(e, names);
            body.add("You've heard of it, but don't know what it is.");
            if (e.hintSource != null) body.add("Heard from: " + sourceText(e.hintSource, names) + ".");
            // What a place you've only heard of is like, as you heard it: whether it's lived in, and by whom.
            for (String f : Places.ours(ref) ? Places.TOLD : new String[0]) {
                Belief b = e.belief(f);
                if (b != null && !b.said().isEmpty()) body.add(factLabel(f) + ":", " " + factText(f, b, s, names));
            }
            heardOf(player, ref, e, body, names);
        } else {
            if (e.identity == Identity.UNIDENTIFIED && truth) body.add(OPERATORS, " the player sees only " + rowName(e, names) + ".");
            else title = itsName(e, names);
            if (e.identity == Identity.KNOWN) nameLines(player, ref, Arrays.asList(title, itsName(e, names)), operator, body, names);
            if (ownName(e) != null) under = "You call it " + ownName(e);
            Map<String, Object> toldName = ref.kind() == Kind.PLACE ? told(player, ref) : null;
            if (under == null && toldName != null && title.equals(toldName.get("name"))) under = "As " + toldName.get("by") + " calls it";
            if (ref.kind() == Kind.PLACE && refs.size() > 1) {
                List<String> also = new ArrayList<>();
                for (SubjectRef r : refs.subList(1, refs.size())) also.add(rowName(k.store().player(player).entry(r), names));
                body.add("Also here:", " " + join(also));
            }
            if (Places.ours(ref)) {
                List<String> here = new ArrayList<>();
                for (Entry x : placesIn(player, ref)) here.add(rowName(x, names));
                if (!here.isEmpty()) body.add("Places here:", " " + join(here));
            }
            if (ref.kind() == Kind.SET) collectionLines(player, s, body, names);
            if (ref.kind() == Kind.PEOPLE) peopleLines(player, s, operator, body, names);
            factLines(player, refs, body, names);
            if (ref.kind() == Kind.PLACE) whySilent(player, e, body, names);
            for (SubjectRef r : refs) yields(player, r, names, body, counts);
            for (SubjectRef r : refs) sources(player, r, names, body, counts);
        }
        if (truth) {
            for (SubjectRef r : refs) truth(k.store().subject(r), names, body);
        }
        Page out = body.page(title);
        out.under = under;
        return out;
    }

    /** Why a place's aura is silent, once they know the reason: a hint at how to bring it back. */
    private void whySilent(String player, Entry place, Body body, Names names) {
        Belief state = place.belief(Auras.STATE);
        Belief why = place.belief(Auras.WHY);
        SubjectRef line = state == null || why == null || !Auras.PAUSED.equals(state.value()) || !(why.value() instanceof String) ? null : SubjectRef.parse((String) why.value());
        if (line == null || k.songs() == null || !k.songs().knows(player, line)) return;
        body.add("Why:", " " + k.songs().shown(player, line, key -> names.name(null, key)));
    }

    /** Whether the player knows a tune, and where they got it: nothing else says so (playtest 2026-12-03). */
    private String tuneText(String player, Entry e, Names names) {
        if (!k.songs().knows(player, e.subject)) return "You don't know this tune yet. Hear somebody who knows it sing a whole verse, and you'll pick it up.";
        for (Belief.Said s : e.belief("known").said()) {
            if (s.source.type == SourceType.TEXT && s.source.id != null && s.source.id.startsWith(knowitall.sidecar.Teacher.SOURCE)) {
                String on = whoText(s.source.id, names);
                return "You know the tune. You read its notes" + (on == null ? "." : ": " + on + ".");
            }
            if (s.source.type == SourceType.TEXT) {
                SubjectRef book = s.source.id == null ? null : SubjectRef.parse(s.source.id);
                return "You know the tune. You read its notes" + (book == null ? "." : " in \"" + name(book, names) + "\".");
            }
            if (s.source.type != SourceType.EXPERIENCE) continue;
            String who = whoText(s.source.id, names);
            return "You know the tune. You picked it up by ear" + (who == null ? "." : ", from " + who + ".");
        }
        return "You know the tune.";
    }

    /** What an operator's page says and a player's doesn't starts with this. */
    static final String OPERATORS = "For operators:";

    /** What a subject truly is, in words: what it is, then each true fact on a line of its own, then its names. */
    private void truth(Subject s, Names names, Body body) {
        StringBuilder b = new StringBuilder(" ").append(s.ref.text()).append(", from ").append(s.origin);
        if (s.display != Display.JOURNAL) b.append(", hidden from players (").append(s.display.text()).append(')');
        body.add(OPERATORS, b.append('.').toString());
        for (Map.Entry<String, Object> f : s.current().facts.entrySet()) {
            body.add("In truth, " + f.getKey() + ":", " " + valueText(f.getValue(), names));
        }
        if (!s.nameHistory().isEmpty()) body.add("Its names:", " " + nameHistoryText(s, names) + ".");
    }

    /** Each fact on one line, from the subject it's best known of: seen over told, then surer over less sure. */
    private void factLines(String player, List<SubjectRef> refs, Body body, Names names) {
        Map<String, SubjectRef> of = new LinkedHashMap<>();
        for (SubjectRef r : refs) {
            boolean history = !k.nameHistory().known(player, r).isEmpty() || k.nameHistory().custom(player, r) != null;
            for (Map.Entry<String, Belief> b : k.store().player(player).entry(r).beliefs().entrySet()) {
                if (hiddenFact(b.getKey()) || b.getValue().said().isEmpty()) continue;
                if (history && (b.getKey().equals("named") || b.getKey().equals(Places.BEFORE))) continue; // the names say it
                SubjectRef had = of.get(b.getKey());
                if (had == null || surer(b.getValue(), k.store().player(player).entry(had).belief(b.getKey()))) of.put(b.getKey(), r);
            }
        }
        for (Map.Entry<String, SubjectRef> f : of.entrySet()) {
            body.add(factLabel(f.getKey()) + ":", " " + factText(f.getKey(), k.store().player(player).entry(f.getValue()).belief(f.getKey()), k.store().subject(f.getValue()), names));
        }
    }

    /** What a people is part of, and who the player knows to be one of them: its kinds, met or told of, and peoples within it. */
    private void peopleLines(String player, Subject people, boolean operator, Body body, Names names) {
        Entry over = people.parent == null ? null : k.store().player(player).entry(people.parent);
        if (over != null && over.identity == Identity.KNOWN && visible(over, operator)) body.add("Part of:", " " + name(people.parent, names));
        List<String> creatures = new ArrayList<>();
        List<String> peoples = new ArrayList<>();
        for (Entry e : k.store().player(player).entries().values()) {
            if (e.identity != Identity.KNOWN || !visible(e, operator)) continue;
            Subject s = e.subject.kind() == Kind.PEOPLE ? k.store().subject(e.subject) : null;
            Belief of = e.belief(Knowledge.MEMBER_OF);
            List<String> in = s != null && people.ref.equals(s.parent) ? peoples
                : e.subject.kind() == Kind.CREATURE && of != null && people.ref.text().equals(of.value()) ? creatures : null;
            String n = in == null ? null : rowName(e, names);
            if (n != null && !in.contains(n)) in.add(n); // many roles go by one name
        }
        if (!peoples.isEmpty()) body.add("Among them:", " " + join(peoples));
        if (!creatures.isEmpty()) body.add("Kinds:", " " + join(creatures));
    }

    private static boolean surer(Belief a, Belief b) {
        if (a.firstHand() != b.firstHand()) return a.firstHand();
        return a.confidence() > b.confidence();
    }

    private void collectionLines(String player, Subject set, Body body, Names names) {
        hledjolf.knowitall.api.CollectionView c = k.collection(player, set.ref.text());
        if (c == null) return;
        if (completed(player, set.ref)) body.add("Complete.");
        String song = songProgress(player, set, c.totalRevealed);
        if (song != null) {
            body.add("You know:", " " + song + (c.totalRevealed ? "" : "; you don't know how many there are"));
        } else {
            body.add(c.totalRevealed ? "Collected " + c.collected + " of " + c.total + "." : c.collected + " found so far; you don't know how many there are.");
            if (c.unknownCount > 0) body.add(c.unknownCount + " more you know of but haven't identified.");
        }
        if (nested(set)) {
            for (String l : memberLines(player, set, names)) body.add("  " + l);
        }
    }

    /** A set holding sets, lines or tunes: shown as a tree of text rather than icons. */
    public boolean nested(Subject set) {
        if (set.set == null) return false;
        for (SubjectRef m : k.members(set)) {
            if (m.kind() == Kind.SET || m.kind() == Kind.LORE || m.kind() == Kind.TUNE) return true;
        }
        return false;
    }

    String sourceText(knowitall.model.Source s, Names names) {
        String named = whoText(s.id, names);
        String who = s.id == null ? "" : " (" + (named == null ? s.id : named) + ")";
        return s.type.text() + who + ("untrusted".equals(s.trust) ? ", not to be trusted" : "");
    }

    /** A fact's key as a label: {@code lastSeen} and {@code Mod:Name/last_seen} are both "Last seen". */
    static String factLabel(String fact) {
        if (fact.equals("located")) return "Where";
        String f = fact.substring(fact.lastIndexOf('/') + 1);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < f.length(); i++) {
            char c = f.charAt(i);
            if (c == '_' || c == '-') b.append(' ');
            else if (i > 0 && Character.isUpperCase(c) && Character.isLowerCase(f.charAt(i - 1))) b.append(' ').append(Character.toLowerCase(c));
            else b.append(c);
        }
        return capital(b.toString());
    }

    private String factText(String fact, Belief b, Subject s, Names names) {
        StringBuilder l = new StringBuilder(valueText(b.value(), names));
        if (b.firstHand()) {
            l.append(" (seen yourself)");
        } else if (!(b.value() instanceof Boolean && fromCompleting(b))) {
            l.append(" (").append(Math.round(b.confidence() * 100)).append("% sure)");
        }
        Object truth = s == null ? null : s.fact(fact);
        // What they saw themselves they have no reason to doubt, whatever has become of it since.
        if (truth != null && !sameValue(truth, b.value()) && !b.firstHand()) l.append(", may be out of date");
        if (b.contradicted()) l.append("; your notes disagree");
        return l.toString();
    }

    /** Every source of it is a collection they completed (its onComplete): what they earned, not what they were told. */
    private static boolean fromCompleting(Belief b) {
        if (b.said().isEmpty()) return false;
        for (Belief.Said s : b.said()) {
            if (s.source.type != SourceType.TEXT || s.source.id == null || !s.source.id.startsWith("set:")) return false;
        }
        return true;
    }

    static boolean sameValue(Object a, Object b) {
        if (a instanceof Number && b instanceof Number) return ((Number) a).doubleValue() == ((Number) b).doubleValue();
        return a == null ? b == null : a.equals(b);
    }

    /** A value as a person would read it, never as JSON: a language key as its text, a list or a map in words. */
    String valueText(Object v, Names names) {
        if (v == null) return "nothing";
        if (Boolean.TRUE.equals(v)) return "yes";
        if (Boolean.FALSE.equals(v)) return "no";
        if (v instanceof Map) {
            Map<String, Object> m = Obj.map(v);
            if (m.containsKey("min") && m.containsKey("max")) {
                String lo = number(m.get("min"));
                String hi = number(m.get("max"));
                Object n = m.get("n");
                return (lo.equals(hi) ? lo : lo + " to " + hi) + (n == null ? "" : " (" + number(n) + " seen)");
            }
            if (m.containsKey("world") && m.containsKey("x") && m.containsKey("z")) {
                String in = names.world(String.valueOf(m.get("world")));
                return Math.round(Obj.num(m, "x", 0)) + ", " + Math.round(Obj.num(m, "y", 0)) + ", " + Math.round(Obj.num(m, "z", 0)) + (in == null ? "" : ", in " + in);
            }
            List<String> parts = new ArrayList<>();
            for (Map.Entry<String, Object> x : m.entrySet()) parts.add(x.getKey() + ": " + valueText(x.getValue(), names));
            return parts.isEmpty() ? "nothing" : join(parts);
        }
        if (v instanceof List) {
            List<String> parts = new ArrayList<>();
            for (Object x : (List<?>) v) parts.add(valueText(x, names));
            return parts.isEmpty() ? "nothing" : join(parts);
        }
        if (v instanceof Number) return number(v);
        String t = String.valueOf(v);
        if (languageKey(t)) {
            String n = names.name(null, t);
            if (n != null && !n.isEmpty()) return n;
        }
        SubjectRef ref = SubjectRef.parse(t);
        return ref != null && k.store().subject(ref) != null ? name(ref, names) : t;
    }

    /** Text such as {@code server.map.region.Zone1_Spawn}: letters first, dots between words, nothing else. */
    static boolean languageKey(String t) {
        boolean dot = false;
        char before = '.';
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            boolean letter = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
            if (before == '.' && !letter) return false;
            if (c == '.') dot = true;
            else if (!letter && !(c >= '0' && c <= '9') && c != '_' && c != '-') return false;
            before = c;
        }
        return dot && before != '.';
    }

    static String number(Object v) {
        if (!(v instanceof Number)) return String.valueOf(v);
        double d = ((Number) v).doubleValue();
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
        return String.valueOf(Math.round(d * 10) / 10.0);
    }

    static String odds(KnownSource x) {
        if (x.beliefOdds < 0) return x.how.equals("experience") ? "seen" : x.how;
        return (everyTime(x) ? "every time" : percent(x.beliefOdds)) + (x.trials > 0 ? " in " + x.trials + (x.trials == 1 ? " try" : " tries") : ", " + x.how);
    }

    /**
     * It has come every time so far, and no bonus moves the estimate. The estimate itself stays careful (1 in 1 is 75%,
     * INTERACTIONS-AND-DROPS.md §2), but beside a count it reads as a mistake (playtest 2026-12-03).
     */
    static boolean everyTime(KnownSource x) {
        return x.trials > 0 && Math.abs(x.beliefOdds - (x.trials + 0.5) / (x.trials + 1)) < 1e-9;
    }

    private static String percent(double p) {
        long pct = Math.round(p * 100);
        return pct == 0 && p > 0 ? "under 1%" : pct + "%";
    }

    /** How often, in words, from this believed chance up (INTERACTIONS-AND-DROPS.md §2; thresholds are data). */
    private static final Object[][] WORDS = {{0.95, "always"}, {0.65, "usually"}, {0.35, "about half the time"}, {0.1, "sometimes"}, {0.0, "rarely"}};
    /** Under this many tries, the words come with "as far as you can tell". */
    static final int FEW = 5;

    static String word(KnownSource x) {
        if (x.beliefOdds < 0) return x.how.equals("experience") ? "seen" : x.how;
        for (Object[] w : WORDS) {
            if (x.beliefOdds >= (Double) w[0]) return (String) w[1];
        }
        return "never yet";
    }

    /**
     * An action as a player would say it: {@code break:shears} is "break with shears". A soft block (a flower, a pot)
     * is broken too, by any blow: {@code soft} is the game's word, and such a block has no plain {@code break} beside it.
     */
    static String doing(String action) {
        int c = action.indexOf(':');
        if (action.equals("soft")) return "break";
        if (c < 0) return action.replace('_', ' ');
        if (action.startsWith("affordance:")) return action.substring(c + 1).replace('_', ' ');
        String how = action.substring(c + 1);
        return action.substring(0, c) + " with " + how.substring(how.lastIndexOf('/') + 1).replace('_', ' ');
    }

    private String places(Counter c, Names names) {
        List<String> in = new ArrayList<>();
        for (String where : c.foundIn().keySet()) {
            SubjectRef r = SubjectRef.parse(where);
            if (r != null && in.size() < 3) in.add(name(r, names));
        }
        return join(in);
    }

    private String itemName(String id, Names names) {
        SubjectRef item = SubjectRef.parse("item:" + id);
        return item == null ? id : name(item, names);
    }

    /**
     * What it gives. In words on the screen; with counts on Inspect ("Kill, 23 times: hide 11 (about 48%)"), where the
     * counts from before an update changed the list follow (decisions 13 and 14).
     */
    private void yields(String player, SubjectRef ref, Names names, Body body, boolean counts) {
        Map<String, List<Knowledge.Yield>> by = new TreeMap<>();
        for (Knowledge.Yield y : k.yields(player, ref)) {
            String place = y.counter == null || y.counter.place == null ? "" : y.counter.place;
            by.computeIfAbsent(y.source.action + "|" + place, a -> new ArrayList<>()).add(y);
        }
        for (List<Knowledge.Yield> l : by.values()) {
            String action = l.get(0).source.action;
            Counter c = null;
            long most = 0;
            List<String> items = new ArrayList<>();
            for (Knowledge.Yield y : l) {
                if (y.counter != null && (c == null || y.counter.trials > c.trials)) c = y.counter;
                most = Math.max(most, y.source.trials);
                Counter.Tally t = y.counter == null ? null : y.counter.items().get(y.source.item);
                String n = itemName(y.source.item, names);
                if (!counts || t == null) items.add(n + " " + word(y.source));
                else items.add(n + " " + t.seen + (y.source.beliefOdds < 0 ? "" : everyTime(y.source) ? " (every time so far)" : " (about " + percent(y.source.beliefOdds) + ")"));
            }
            String where = c == null ? "" : places(c, names);
            long pct = Math.round(k.bonusNow(player, ref, action) * 100);
            String bonus = pct == 0 ? "" : " (your bonuses here: " + (pct > 0 ? "+" : "") + pct + "%)";
            if (!counts) {
                body.add("When you " + doing(action) + " it" + (where.isEmpty() ? "" : " in " + where) + ":", " " + join(items)
                    + (most > 0 && most < FEW ? ", as far as you can tell" : "") + bonus);
                continue;
            }
            String tier = c == null || c.place == null ? "" : " (" + c.place.replace('_', ' ') + (where.isEmpty() ? "" : "; found in " + where) + ")";
            body.add(capital(doing(action)) + tier + (c == null || c.trials == 0 ? "" : ", " + times(c.trials)) + ":", " " + join(items) + bonus);
        }
        if (!counts) return;
        for (Counter c : k.store().player(player).counters().values()) {
            if (!c.subject.equals(ref)) continue;
            if (c.trials > 0 && c.items().isEmpty()) body.add(capital(doing(c.action)) + ", " + times(c.trials) + ":", " nothing yet");
            for (int i = c.past().size() - 1; i >= 0; i--) {
                Counter p = c.past().get(i);
                if (p.trials == 0) continue;
                List<String> items = new ArrayList<>();
                for (Map.Entry<String, Counter.Tally> t : p.items().entrySet()) items.add(itemName(t.getKey(), names) + " " + t.getValue().seen);
                body.add("Before the update:", " " + doing(p.action) + ", " + times(p.trials) + ": " + (items.isEmpty() ? "nothing" : join(items)));
            }
        }
    }

    private static String times(long n) {
        return n == 1 ? "once" : n + " times";
    }

    public static String capital(String s) {
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
    }

    private void sources(String player, SubjectRef ref, Names names, Body body, boolean counts) {
        List<KnownSource> known = new ArrayList<>(k.knownSources(player, ref.text()));
        Collections.sort(known, (a, b) -> Integer.compare(sourceKind(a.action), sourceKind(b.action))); // stable: each kind as it was
        List<String> from = new ArrayList<>();
        for (KnownSource x : known) {
            SubjectRef f = SubjectRef.parse(x.from);
            String line = (f == null ? x.from : name(f, names)) + " (" + doing(x.action) + ", " + (counts ? odds(x) : word(x)) + ")";
            if (!from.contains(line)) from.add(line);
        }
        if (from.isEmpty()) return;
        String label = "Comes from:";
        // One source a line, like a list: in a row they were hard to read.
        if (from.size() == 1) {
            if (!body.lines.contains(label + " " + from.get(0))) body.add(label, " " + from.get(0));
            return;
        }
        if (!body.lines.contains(label)) body.add(label, "");
        for (String f : from) {
            if (!body.lines.contains(SOURCE + f)) body.add(SOURCE + f);
        }
    }

    /** Each source's line under "Comes from:" starts with this. */
    public static final String SOURCE = "   - ";

    /** The kinds of source, in the order "Comes from:" lists them. */
    static final String[][] SOURCE_KINDS = {
        // gathered: broken, cut, picked, farmed
        {"break", "soft", "harvest", "farm", "gather", "mine", "chop", "pick", "fish", "shear"},
        // hunted: what creatures leave
        {"kill", "hunt", "butcher", "skin"},
        // found: chests and other containers, shelves
        {"open", "affordance", "search", "loot", "browse"},
        // made: crafted, processed, salvaged
        {"craft", "process", "salvage", "recycle", "cook", "smelt", "brew"},
    };

    /**
     * Where an action puts a source: gathered, hunted, found, made, and last what's given (a trade, a reward, a gift,
     * another mod's report), with anything not named here. "break:Tool_Hatchet" is breaking.
     */
    public static int sourceKind(String action) {
        if (action == null) return SOURCE_KINDS.length;
        int c = action.indexOf(':');
        String verb = c < 0 ? action : action.substring(0, c);
        for (int i = 0; i < SOURCE_KINDS.length; i++) {
            for (String v : SOURCE_KINDS[i]) {
                if (v.equals(verb)) return i;
            }
        }
        return SOURCE_KINDS.length;
    }

    static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) b.append(b.length() == 0 ? "" : ", ").append(s);
        return b.toString();
    }

    // ------------------------------------------------------------------ commands

    /** Splits on spaces and tabs (the core may not use regex). */
    public static List<String> words(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        StringBuilder w = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == ' ' || c == '\t') {
                if (w.length() > 0) out.add(w.toString());
                w.setLength(0);
            } else {
                w.append(c);
            }
        }
        if (w.length() > 0) out.add(w.toString());
        if (!out.isEmpty()) {
            String first = out.get(0).toLowerCase(Locale.ROOT);
            if (first.startsWith("/")) first = first.substring(1);
            if (first.equals("fieldnotes") || first.equals("fn")) out.remove(0);
        }
        return out;
    }

    /** A typed value: true/false, a whole or decimal number, JSON, or else the text itself. */
    public static Object parseValue(String text) {
        if (text.equals("true")) return Boolean.TRUE;
        if (text.equals("false")) return Boolean.FALSE;
        if (text.startsWith("{") || text.startsWith("[")) {
            try {
                return Json.parse(text);
            } catch (RuntimeException e) {
                return text;
            }
        }
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            // not a whole number
        }
        try {
            double d = Double.parseDouble(text);
            if (!Double.isNaN(d) && !Double.isInfinite(d)) return d;
        } catch (NumberFormatException e) {
            // not a number
        }
        return text;
    }

    /** The commands, as help: from {@link Commands}, the table ModUpdateAutomater's list is written from too. */
    static void usage(Reply r, boolean operator) {
        r.lines.addAll(Commands.help(operator));
    }

    /** Runs one {@code /fieldnotes} line. */
    public Reply run(String raw, Env env) {
        List<String> w = words(raw);
        Reply r = new Reply();
        String sub = w.isEmpty() ? "" : w.get(0).toLowerCase(Locale.ROOT);
        String me = env.actor();
        switch (sub) {
            case "":
                if (me == null) {
                    usage(r, env.operator());
                } else {
                    r.open = true;
                }
                return r;
            case "text":
                if (me == null) return refuse(r, "Only a player has Field Notes; operators: /fieldnotes op inspect <player>.");
                r.lines.addAll(summary(me, false, null));
                return r;
            case "list": {
                if (me == null) return refuse(r, "Only a player has Field Notes; operators: /fieldnotes op inspect <player>.");
                Tab t = w.size() < 2 ? null : Tab.of(w.get(1));
                if (t == null) return refuse(r, "Usage: /fieldnotes list <tab> [search]. Tabs: collections, materials, creatures, peoples, places, rumours.");
                r.lines.addAll(list(me, t, rest(w, 2), false, env.names()));
                return r;
            }
            case "notices": {
                if (me == null) return refuse(r, "Only a player has Field Notes; operators: /fieldnotes op set Toasts on|off.");
                String v = w.size() < 2 ? "" : w.get(1).toLowerCase(Locale.ROOT);
                if (!v.equals("on") && !v.equals("off")) return refuse(r, "Usage: /fieldnotes notices on|off (now " + (toasts.wantedBy(me) ? "on" : "off") + ")");
                toasts.wanted(me, v.equals("on"));
                r.lines.add(v.equals("off") ? "Field Notes won't tell you of new entries any more. They're still written down."
                    : "Field Notes tells you of new entries." + (toasts.on ? "" : " On this server an operator has turned that off."));
                return r;
            }
            case "look":
                if (me == null) return refuse(r, "Only a player can look at something.");
                r.look = true;
                return r;
            case "sing": {
                if (me == null) return refuse(r, "Only a player can sing.");
                if (k.songs() == null) return refuse(r, "Songs aren't running in this world.");
                String what = rest(w, 1);
                if (what.isEmpty()) return refuse(r, "Usage: /fieldnotes sing <song> [verse number | refrain]");
                SubjectRef t = singTarget(me, what, env.names());
                if (t == null) return refuse(r, "You don't know a song called \"" + what + "\".");
                String why = k.songs().mayRecite(me, t);
                if (why != null) return refuse(r, "You can't sing that: " + why + ".");
                r.sing = t;
                return r;
            }
            case "name":
            case "unname": {
                if (me == null) return refuse(r, "Only a player names things in their notes.");
                boolean drop = sub.equals("unname");
                String all = rest(w, 1);
                String usage = drop ? "Usage: /fieldnotes unname <what your notes call it>" : "Usage: /fieldnotes name <what your notes call it> <your name for it>";
                if (all.isEmpty()) return refuse(r, usage);
                Entry e;
                String mine = "";
                int as = drop ? -1 : all.toLowerCase(Locale.ROOT).indexOf(" as ");
                if (drop) {
                    e = called(me, all, env.names(), r);
                } else if (as > 0 && (e = calledQuietly(me, all.substring(0, as).trim(), env.names())) != null) {
                    mine = all.substring(as + 4);
                } else {
                    // The longest start of it that's something in their notes; the rest is the new name.
                    e = null;
                    List<String> parts = words(all);
                    for (int n = parts.size() - 1; n >= 1 && e == null; n--) {
                        e = calledQuietly(me, String.join(" ", parts.subList(0, n)), env.names());
                        if (e != null) mine = String.join(" ", parts.subList(n, parts.size()));
                    }
                    // "/fn name Bear Rock": the place they stand in, when nothing in their notes is called that.
                    SubjectRef standing = e == null ? env.here(me) : null;
                    Entry there = standing == null ? null : k.store().player(me).entry(standing);
                    if (there != null && there.identity == Identity.KNOWN) {
                        e = there;
                        mine = all;
                    } else if (e == null) {
                        called(me, all, env.names(), r);
                        return r.refused ? r : refuse(r, usage);
                    }
                    if (mine.equalsIgnoreCase("as")) return refuse(r, usage);
                }
                if (e == null) return r;
                r.lines.add(rename(me, e.subject, drop ? "" : mine, env.names()));
                r.refused = r.lines.get(r.lines.size() - 1).startsWith("!");
                if (r.refused) r.lines.set(r.lines.size() - 1, r.lines.get(r.lines.size() - 1).substring(1));
                return r;
            }
            case "op":
                if (!env.operator()) return refuse(r, "Only operators can use /fieldnotes op.");
                op(w, env, r);
                return r;
            default:
                usage(r, env.operator());
                return r;
        }
    }

    private knowitall.model.Source own() {
        return new knowitall.model.Source(SourceType.EXPERIENCE, null, "trusted", k.now());
    }

    /**
     * The thing in a player's notes they mean: by the name it's shown by, then by any name they know it by, then by its
     * reference. Null, refused, when there's none or more than one.
     */
    private Entry called(String player, String what, Names names, Reply r) {
        List<Entry> found = calledAll(player, what, names);
        if (found.size() == 1) return found.get(0);
        refuse(r, found.isEmpty() ? "Nothing in your notes is called \"" + what + "\"." : "More than one thing in your notes is called \"" + what + "\".");
        return null;
    }

    /** The same, with nothing said when there's none or more than one. */
    private Entry calledQuietly(String player, String what, Names names) {
        List<Entry> found = calledAll(player, what, names);
        return found.size() == 1 ? found.get(0) : null;
    }

    private List<Entry> calledAll(String player, String what, Names names) {
        String q = what.trim().toLowerCase(Locale.ROOT);
        List<Entry> shown = new ArrayList<>();
        List<Entry> known = new ArrayList<>();
        if (q.isEmpty()) return shown;
        for (Entry e : k.store().player(player).entries().values()) {
            if (e.identity != Identity.KNOWN || !visible(e, false) || tab(e) == null) continue;
            String own = ownName(e);
            if ((own != null && own.toLowerCase(Locale.ROOT).equals(q)) || itsName(e, names).toLowerCase(Locale.ROOT).equals(q)
                || rowName(e, names).toLowerCase(Locale.ROOT).equals(q) || e.subject.text().equalsIgnoreCase(q)) {
                shown.add(e);
            } else if (knownAsExactly(player, e, q, names)) {
                known.add(e);
            }
        }
        return shown.isEmpty() ? known : shown;
    }

    /**
     * A player's own name for something in their notes, or with an empty one, back to its own (CONTRACT.md §12.7). What to
     * tell them; a refusal starts with "!".
     */
    public String rename(String player, SubjectRef ref, String typed, Names names) {
        Entry e = k.store().player(player).entry(ref);
        if (e == null || e.identity != Identity.KNOWN || !visible(e, false)) return "!That isn't in your notes.";
        String was = rowName(e, names);
        if (typed == null || typed.trim().isEmpty()) {
            if (ownName(e) == null) return "!You haven't given " + was + " a name of your own.";
            k.learnAs(player, ref, NameHistory.FACT, Collections.singletonMap("custom", ""), own());
            return "Your notes call it " + rowName(k.store().player(player).entry(ref), names) + " again.";
        }
        if (!settings.bool(Settings.OWN_NAMES)) return "!Naming things in your notes is turned off on this server.";
        String mine = NameHistory.ownName(typed);
        int longest = Math.min(NameEntry.LONGEST, settings.integer(Settings.OWN_NAME_LENGTH));
        if (mine == null || mine.length() > longest) return "!A name is 1 to " + longest + " letters.";
        k.learnAs(player, ref, NameHistory.FACT, Collections.singletonMap("custom", mine), own());
        k.deed(player, ref, Knowledge.NAMED);
        return "In your notes, " + itsName(e, names) + " is now " + mine + ". Only you see that name.";
    }

    /** One setting as an operator reads it: "Seeing.OwnNameLength: 40 (this world's; the server's is 32)". */
    public String settingLine(Setting s) {
        String from = settings.from(s.key);
        if (from.equals("default") && s.overridesMods) return "  " + s.key + ": each mod's own";
        String v = Setting.show(settings.get(s.key));
        if (from.equals("world")) return "  " + s.key + ": " + v + " (this world's; the server's is " + Setting.show(settings.serverValue(s.key)) + ")";
        if (from.equals("default")) return "  " + s.key + ": " + v + " (the default)";
        // The server's config.json lists every setting, so most come from it: say when that's the default too.
        return "  " + s.key + ": " + v + (s.def != null && v.equals(Setting.show(s.def)) ? " (the server's, which is the default)" : " (the server's)");
    }

    private void settingsList(Reply r) {
        r.lines.add("Settings in this world. /fieldnotes op set <name> <value> sets one here; <name> default goes back to the server's:");
        for (Setting s : Settings.ALL) r.lines.add(settingLine(s));
    }

    private boolean knownAsExactly(String player, Entry e, String lower, Names names) {
        for (NameHistory.Known n : k.nameHistory().known(player, e.subject)) {
            if (nameText(n.entry.name, names).toLowerCase(Locale.ROOT).equals(lower)) return true;
        }
        return false;
    }

    private static Reply refuse(Reply r, String line) {
        r.lines.add(line);
        r.refused = true;
        return r;
    }

    private static String rest(List<String> w, int from) {
        StringBuilder b = new StringBuilder();
        for (int i = from; i < w.size(); i++) b.append(i == from ? "" : " ").append(w.get(i));
        return b.toString();
    }

    private void op(List<String> w, Env env, Reply r) {
        String sub = w.size() < 2 ? "" : w.get(1).toLowerCase(Locale.ROOT);
        String operatorId = env.actor() == null ? "console" : env.actor();
        switch (sub) {
            case "tell": {
                tell(w, env, r, operatorId);
                return;
            }
            case "grant":
            case "correct": {
                if (w.size() < (sub.equals("grant") ? 5 : 6)) {
                    refuse(r, "Usage: /fieldnotes op " + sub + " <player> <subject> <fact>" + (sub.equals("grant") ? " [value]" : " <value>"));
                    return;
                }
                String p = env.playerId(w.get(2));
                Subject s = subject(w.get(3), r);
                if (p == null) {
                    refuse(r, "No player " + w.get(2) + ".");
                    return;
                }
                if (s == null) return;
                if (s.status() != SubjectStatus.PRESENT) {
                    refuse(r, s.ref.text() + " is " + s.status().text() + ".");
                    return;
                }
                Object v = w.size() > 5 ? parseValue(rest(w, 5)) : Boolean.TRUE;
                k.operatorLearn(p, s.ref, w.get(4), v, operatorId);
                r.lines.add((sub.equals("grant") ? "Granted " : "Corrected ") + w.get(2) + ": " + s.ref.text() + " " + w.get(4) + " = " + Json.write(v) + ".");
                return;
            }
            case "revoke": {
                if (w.size() != 5) {
                    refuse(r, "Usage: /fieldnotes op revoke <player> <subject> <fact>");
                    return;
                }
                String p = env.playerId(w.get(2));
                SubjectRef ref = SubjectRef.parse(w.get(3));
                if (p == null || ref == null) {
                    refuse(r, p == null ? "No player " + w.get(2) + "." : "Not a subject reference: " + w.get(3));
                    return;
                }
                r.lines.add(k.revoke(p, ref, w.get(4)) ? w.get(2) + " forgot " + ref.text() + " " + w.get(4) + "."
                    : w.get(2) + " didn't know " + ref.text() + " " + w.get(4) + ".");
                return;
            }
            case "forget": {
                forget(w, env, r, operatorId);
                return;
            }
            case "inspect": {
                if (w.size() < 3) {
                    refuse(r, "Usage: /fieldnotes op inspect <player> [tab] [search]");
                    return;
                }
                String p = env.playerId(w.get(2));
                if (p == null) {
                    refuse(r, "No player " + w.get(2) + ".");
                    return;
                }
                Tab t = w.size() < 4 ? null : Tab.of(w.get(3));
                if (w.size() >= 4 && t == null) {
                    refuse(r, "No tab " + w.get(3) + ".");
                    return;
                }
                if (t == null) {
                    r.lines.addAll(summary(p, true, w.get(2)));
                    int counters = k.store().player(p).counters().size();
                    r.lines.add(counters + " trial counters; /fieldnotes op inspect " + w.get(2) + " <tab> for the rows, with the truth behind each ???.");
                    List<Forgotten> f = k.store().player(p).forgotten();
                    if (!f.isEmpty()) r.lines.add("Made to forget " + times(f.size()) + ", the last first:");
                    for (int i = f.size() - 1; i >= 0 && i >= f.size() - 5; i--) {
                        Forgotten x = f.get(i);
                        String who = env.names().person(x.by);
                        r.lines.add("  " + x.what + ", by " + (who == null ? x.by : who) + ", " + ago(k.now().wall - x.at.wall) + " ago (" + size(x) + ")");
                    }
                } else {
                    r.lines.addAll(list(p, t, rest(w, 4), true, env.names()));
                }
                return;
            }
            case "truth": {
                if (w.size() < 5) {
                    refuse(r, "Usage: /fieldnotes op truth <subject> <fact> <value>");
                    return;
                }
                Subject s = subject(w.get(2), r);
                if (s == null) return;
                Object v = parseValue(rest(w, 4));
                Result res = k.setTruth(s.ref, w.get(3), v);
                r.lines.add(res.ok() ? "True value set: " + s.ref.text() + " " + w.get(3) + " = " + Json.write(v) + " (source operator)."
                    : "Refused: " + res.reason() + " " + res.detail());
                return;
            }
            case "givebook": {
                if (w.size() < 4) {
                    refuse(r, "Usage: /fieldnotes op givebook <player> <book>");
                    return;
                }
                String p = env.playerId(w.get(2));
                if (p == null) {
                    refuse(r, "No player " + w.get(2) + ".");
                    return;
                }
                String id = w.get(3);
                SubjectRef b = SubjectRef.parse(id.startsWith("book:") ? id : "book:" + id);
                if (b == null || books == null || !books.books.containsKey(b.text())) {
                    refuse(r, "No book " + id + ". Books: " + (books == null || books.books.isEmpty() ? "none" : join(new ArrayList<>(books.books.keySet()))) + ".");
                    return;
                }
                r.giveBook = b;
                r.giveTo = p;
                return;
            }
            case "set": {
                if (w.size() < 3) {
                    settingsList(r);
                    return;
                }
                Setting s = Settings.find(w.get(2));
                if (s == null) {
                    refuse(r, "No setting " + w.get(2) + ". Type /fieldnotes op set to see them all.");
                    return;
                }
                if (w.size() < 4) {
                    r.lines.add(settingLine(s));
                    r.lines.add("  " + s.label + ". Takes " + s.range() + (s.description == null ? "." : ". " + s.description));
                    return;
                }
                String value = rest(w, 3);
                if (value.equalsIgnoreCase("default")) {
                    boolean had = settings.clear(s.key);
                    applySettings();
                    r.settingsChanged = had;
                    r.lines.add((had ? "Done: this world uses the server's value again. " : "Nothing to change: this world already uses the server's value. ")
                        + settingLine(s).trim());
                    return;
                }
                try {
                    settings.override(s.key, s.parse(value));
                } catch (IllegalArgumentException x) {
                    refuse(r, x.getMessage());
                    return;
                }
                applySettings();
                r.settingsChanged = true;
                r.lines.add("In this world, " + settingLine(s).trim() + ". /fieldnotes op set " + s.name() + " default goes back to the server's.");
                return;
            }
            case "dormant": {
                List<String> d = new ArrayList<>();
                for (Subject s : k.store().subjects()) {
                    if (s.status() == SubjectStatus.DORMANT) d.add(s.ref.text() + " (" + s.origin + ")");
                }
                r.lines.add(d.isEmpty() ? "Nothing is dormant." : d.size() + " dormant subjects (gone from the game; kept, never deleted):");
                for (int i = 0; i < d.size() && i < 30; i++) r.lines.add("  " + d.get(i));
                if (d.size() > 30) r.lines.add("  ... and " + (d.size() - 30) + " more");
                return;
            }
            case "ids": {
                String prefix = w.size() < 3 ? "" : w.get(2);
                List<String> hits = new ArrayList<>();
                for (Subject s : k.store().subjects()) {
                    if (s.ref.text().startsWith(prefix) && s.status() == SubjectStatus.PRESENT) hits.add(s.ref.text());
                }
                r.lines.add(hits.size() + " ids start with \"" + prefix + "\"" + (hits.isEmpty() ? "." : ":"));
                for (int i = 0; i < hits.size() && i < 30; i++) r.lines.add("  " + hits.get(i));
                if (hits.size() > 30) r.lines.add("  ... and " + (hits.size() - 30) + " more; a longer prefix narrows it.");
                return;
            }
            default:
                usage(r, true);
        }
    }

    /** {@code op forget <player> <what>} (CONTRACT.md §12.6). */
    private void forget(List<String> w, Env env, Reply r, String operatorId) {
        if (w.size() != 4) {
            refuse(r, "Usage: /fieldnotes op forget <player> <subject | set:<id> | kind:<kind> | all>");
            return;
        }
        String p = env.playerId(w.get(2));
        if (p == null || !k.store().players().contains(p)) {
            refuse(r, p == null ? "No player " + w.get(2) + "." : w.get(2) + " has no Field Notes in this world.");
            return;
        }
        String what = w.get(3);
        Forgotten f;
        if (what.equalsIgnoreCase("all")) {
            f = k.forgetAll(p, operatorId);
        } else if (what.startsWith("kind:")) {
            Kind kind = Kind.of(what.substring(5));
            if (kind == null) {
                List<String> kinds = new ArrayList<>();
                for (Kind x : Kind.values()) kinds.add(x.text());
                refuse(r, "No kind " + what.substring(5) + ". Kinds: " + join(kinds) + ".");
                return;
            }
            f = k.forget(p, kind, operatorId);
        } else {
            Subject s = subject(what, r);
            if (s == null) return;
            f = k.forget(p, s.ref, operatorId);
        }
        String cleared = clears(w.get(2), what, true);
        r.lines.add(f.entries + f.counters == 0 ? w.get(2) + " had nothing in their notes about " + f.what + "."
            : (cleared == null ? w.get(2) + " forgot " + f.what : cleared) + ": " + size(f) + ".");
        // It never reaches Proscenium, whose own forget takes a place out of the world for good: say so where it's asked.
        SubjectRef one = SubjectRef.parse(what);
        boolean places = what.equalsIgnoreCase("all") || what.equalsIgnoreCase("kind:place") || (one != null && Places.ours(one));
        if (places && f.entries > 0) r.lines.add(one != null ? ONLY_NOTES : ONLY_NOTES_ALL);
    }

    /**
     * The places a player knows inside this one, A to Z by name: Proscenium's houses in a camp, a mineshaft's pieces.
     * A place with any is a site, to people: the word on screen across the mods (nothing changes in the data).
     */
    public List<Entry> placesIn(String player, SubjectRef ref) {
        List<Entry> out = new ArrayList<>();
        for (Entry x : k.store().player(player).entries().values()) {
            if (!Places.ours(x.subject) || x.identity != Identity.KNOWN || x.display != Display.JOURNAL) continue;
            Subject s = k.store().subject(x.subject);
            if (s != null && ref.equals(s.parent) && !ref.equals(x.subject)) out.add(x);
        }
        return out;
    }

    /** What a player was told a place is called ({@link Places#TOLD_NAME}): {@code {name, by, marked}}, or null. */
    Map<String, Object> told(String player, SubjectRef ref) {
        Entry e = k.store().player(player).entry(ref);
        Belief b = e == null ? null : e.belief(Places.TOLD_NAME);
        Map<String, Object> m = b == null || b.said().isEmpty() ? null : Obj.map(b.value());
        return m == null || !(m.get("name") instanceof String) ? null : m;
    }

    /** Who told a player of a place: as the teller was named, else a person by their id, else a subject they know. */
    private String teller(String player, Map<String, Object> told, Names names) {
        if (told.get("by") instanceof String) return (String) told.get("by");
        String id = told.get("byId") instanceof String ? (String) told.get("byId") : null;
        String who = id == null ? null : names.person(id);
        SubjectRef ref = who == null && id != null ? SubjectRef.parse(id) : null;
        Entry e = ref == null ? null : k.store().player(player).entry(ref);
        if (e != null && e.identity == Identity.KNOWN) who = itsName(e, names);
        return who == null || who.isEmpty() ? "someone" : who;
    }

    /** A ??? place a teller told of: who, and whether they marked it; and which way it lies, as told. */
    private void heardOf(String player, SubjectRef ref, Entry e, Body body, Names names) {
        Belief t = e.belief(Places.TOLD_NAME);
        Map<String, Object> told = t == null || t.said().isEmpty() ? null : Obj.map(t.value());
        if (told != null) body.add(Boolean.TRUE.equals(told.get("marked")) ? "Marked on your map by" : "Heard of from", " " + teller(player, told, names));
        Belief d = e.belief(Places.DIRECTION);
        if (d != null && !d.said().isEmpty() && d.value() instanceof String) body.add("Which way:", " " + d.value());
    }

    /** {@code op tell <player> <place | nearest> <name> [mark [rough]]} (PLACES-CLUSTER2.md 2a), for tests. */
    private void tell(List<String> w, Env env, Reply r, String operatorId) {
        String usage = "Usage: /fieldnotes op tell <player> <place | nearest> <name> [mark [rough]]";
        if (w.size() < 5) {
            refuse(r, usage);
            return;
        }
        String p = env.playerId(w.get(2));
        if (p == null || !k.store().players().contains(p)) {
            refuse(r, p == null ? "No player " + w.get(2) + "." : w.get(2) + " has no Field Notes in this world.");
            return;
        }
        int end = w.size();
        boolean rough = end > 6 && w.get(end - 1).equalsIgnoreCase("rough") && w.get(end - 2).equalsIgnoreCase("mark");
        if (rough) end -= 2;
        boolean mark = rough || (end > 5 && w.get(end - 1).equalsIgnoreCase("mark"));
        if (mark && !rough) end--;
        SubjectRef ref;
        if (w.get(3).equalsIgnoreCase("nearest")) {
            ref = env.nearestUnfound(p);
            if (ref == null) {
                refuse(r, "There's no place near " + w.get(2) + " that they haven't been to.");
                return;
            }
        } else {
            Subject s = subject(w.get(3), r);
            if (s == null) return;
            ref = s.ref;
        }
        String name = String.join(" ", w.subList(4, end)).replace("\"", "").trim();
        Subject s = k.store().subject(ref);
        Map<String, Object> at = null;
        Map<String, Object> truly = mark && s != null ? Obj.map(s.current().facts.get("located")) : null;
        if (truly != null) {
            at = new java.util.TreeMap<>(truly);
            if (rough) {
                // Somewhere about there: an area whose middle is off the spot.
                at.put("x", Obj.num(at, "x", 0) + 24);
                at.put("z", Obj.num(at, "z", 0) - 18);
                at.put("radius", 40L);
            }
        }
        String by = env.actor() == null ? "the console" : env.names().person(env.actor());
        if (by == null) by = "an operator";
        String why = Places.tell(k, p, ref, name, by, operatorId, at, mark);
        if (why != null) {
            refuse(r, "Not told: " + why + ".");
            return;
        }
        r.lines.add("Told " + w.get(2) + " of " + name + " (" + ref.text() + ")" + (mark ? ", marked on their map" + (rough ? " roughly" : "") : "") + ".");
    }

    /** How near a place a landmark may be to steer by, and how near the player a place is to measure from, in blocks. */
    static final double LANDMARK = 120, FROM = 80;

    /**
     * Which way a place lies, as a teller says it once (PLACES-CLUSTER2.md section 3): from the landmark the player knows
     * nearest it ("North-east of the Waking Chamber."); else in minutes' walk from the place they know nearest them, or
     * from where they stand. In the server's words, from the language file. {@code pace}: the game's own, in blocks a second.
     */
    public String direction(String player, SubjectRef to, Map<String, Object> at, double x, double z, double pace, Names names) {
        String world = Obj.str(at, "world");
        double tx = Obj.num(at, "x", 0), tz = Obj.num(at, "z", 0);
        Entry mark = null, from = null;
        double markAway = LANDMARK, fromAway = FROM;
        for (Entry e : k.store().player(player).entries().values()) {
            if (e.subject.equals(to) || e.subject.kind() != Kind.PLACE || e.identity != Identity.KNOWN || e.display != Display.JOURNAL) continue;
            Map<String, Object> p = Markers.where(e);
            if (p == null || !java.util.Objects.equals(world, Obj.str(p, "world"))) continue;
            double px = Obj.num(p, "x", 0), pz = Obj.num(p, "z", 0);
            double d = Math.hypot(px - tx, pz - tz);
            // As near, the bigger one: Green Hollow rather than the camp in it, which stands where it does.
            if (d >= 8 && (d < markAway - 1 || (d < markAway + 1 && mark != null && e.subject.equals(parent(mark))))) {
                mark = e;
                markAway = d;
            }
            double h = Math.hypot(px - x, pz - z);
            if (h < fromAway - 1 || (h < fromAway + 1 && from != null && e.subject.equals(parent(from)))) {
                from = e;
                fromAway = h;
            }
        }
        if (mark != null) {
            Map<String, Object> p = Markers.where(mark);
            String way = said(names, "knowitall.places.way." + Places.way(Obj.num(p, "x", 0), Obj.num(p, "z", 0), tx, tz));
            return said(names, "knowitall.places.dir.landmark", "Way", capital(way), "way", way, "landmark", landmark(mark, names));
        }
        double fx = x, fz = z;
        String of = said(names, "knowitall.places.dir.here");
        if (from != null) {
            Map<String, Object> p = Markers.where(from);
            fx = Obj.num(p, "x", 0);
            fz = Obj.num(p, "z", 0);
            of = landmark(from, names);
        }
        String way = said(names, "knowitall.places.way." + Places.way(fx, fz, tx, tz));
        double seconds = Math.hypot(tx - fx, tz - fz) / Math.max(0.5, pace);
        if (seconds < 60) return said(names, "knowitall.places.dir.short", "way", way, "of", of);
        long minutes = Math.round(seconds / 60);
        return said(names, minutes == 1 ? "knowitall.places.dir.minute" : "knowitall.places.dir.minutes", "minutes", minutes, "way", way, "of", of);
    }

    /** A place to steer by: its own name as it is ("Harrow's End", "Emerald Wilds"), what it's described as with "the". */
    private String landmark(Entry e, Names names) {
        String n = itsName(e, names);
        if (!Places.ours(e.subject)) return !n.isEmpty() && Character.isUpperCase(n.charAt(0)) ? n : "the " + n;
        NameEntry best = k.nameHistory().best(e.player, e.subject);
        if ((best != null && !Places.generic(best)) || told(e.player, e.subject) != null) return n;
        // What it is, as Proscenium says it: "a Kweebec camp" is the Kweebec camp; Green Hollow is Green Hollow.
        String a = Places.hint(k.store().subject(e.subject));
        if (a.startsWith("a ")) return "the " + a.substring(2);
        if (a.startsWith("an ")) return "the " + a.substring(3);
        return a;
    }

    private SubjectRef parent(Entry e) {
        Subject s = k.store().subject(e.subject);
        return s == null ? null : s.parent;
    }

    /** A line from the language file, with its {params} put in. */
    static String said(Names names, String key, Object... params) {
        String t = names.name(null, key);
        for (int i = 0; i + 1 < params.length; i += 2) t = t.replace("{" + params[i] + "}", String.valueOf(params[i + 1]));
        return t;
    }

    /** What an operator's forget of a place does, and doesn't: Proscenium's own forget takes it out of the world. */
    public static final String ONLY_NOTES = "Only their notes change: Proscenium keeps the place, and walking in makes it new to them again.";
    public static final String ONLY_NOTES_ALL = "Only their notes change: Proscenium keeps its places, and walking into one makes it new to them again.";

    /** Forgetting many things at once, in words ("Clear what Alice knows of places"), done or asked; null when it's one thing. */
    static String clears(String who, String what, boolean done) {
        if (what.equalsIgnoreCase("all")) return (done ? "Cleared all of " : "Clear all of ") + who + "'s Field Notes";
        Kind kind = what.startsWith("kind:") ? Kind.of(what.substring(5)) : null;
        return kind == null ? null : (done ? "Cleared what " + who + " knew of " : "Clear what " + who + " knows of ") + many(kind);
    }

    /** "places", as a player would say it. */
    static String many(Kind kind) {
        return kind == Kind.SET ? "collections" : kind == Kind.LORE ? "lore" : kind.text() + "s";
    }

    private static String size(Forgotten f) {
        return f.entries + (f.entries == 1 ? " entry, " : " entries, ") + f.counters + (f.counters == 1 ? " count" : " counts");
    }

    /** A while in its largest whole unit: "3 days". */
    public static String ago(long millis) {
        long n = Math.max(0, millis / 60000);
        String unit = "minute";
        if (n >= 60 * 48) {
            n /= 60 * 24;
            unit = "day";
        } else if (n >= 60) {
            n /= 60;
            unit = "hour";
        }
        return n + " " + unit + (n == 1 ? "" : "s");
    }

    /** A subject as an operator names it. A mod's own may go by its short id, when only one mod has it: {@code set:showcase_woods}. */
    private Subject subject(String text, Reply r) {
        SubjectRef ref = SubjectRef.parse(text);
        Subject s = ref == null ? null : k.store().subject(ref);
        if (s == null && ref != null && ref.id().indexOf('/') < 0) {
            List<String> found = new ArrayList<>();
            for (Subject x : k.store().subjects()) {
                if (x.ref.kind() != ref.kind() || !x.ref.id().endsWith("/" + ref.id())) continue;
                s = x;
                found.add(x.ref.text());
            }
            if (found.size() > 1) {
                refuse(r, "Which one? " + join(found));
                return null;
            }
        }
        if (s == null) {
            refuse(r, ref == null ? "Not a subject reference: " + text + " (kind:id, e.g. block:Rock_Stone)" : "No subject " + text + "; /fieldnotes op ids <prefix> lists them.");
        }
        return s;
    }
}
