package knowitall.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.json.Obj;
import knowitall.model.Belief;
import knowitall.model.Entry;
import knowitall.model.Identity;
import knowitall.model.NameEntry;
import knowitall.model.Source;
import knowitall.model.SourceType;
import knowitall.model.Subject;
import knowitall.model.SubjectStatus;

/**
 * Proscenium's buildings and sites as places in players' notes (CONTRACT.md §12.4), game-neutral. Proscenium says what a
 * place is, and can't call us, so the adapter reads it and hands over a {@link Place}; this writes its true values, in
 * Proscenium's name, and what players know of it:
 * <ul>
 * <li>walking in is knowing it: met, visited, where, what it's called, its kind, what's in it, its state;</li>
 * <li>what changes while they're inside, they see; away, their notes keep what they last saw;</li>
 * <li>a place they were told of and haven't been to is a ???, with what it is and not where.</li>
 * </ul>
 * A place becomes a subject the first time somebody learns of it, so a world's thousands of buildings cost nothing.
 */
public final class Places {
    public static final String OWNER = "Hledjolf:Proscenium";
    /** Facts in Proscenium's namespace. */
    static final String KIND = OWNER + "/kind";
    public static final String NAME = OWNER + "/name";
    /** The name as a sentence first says it: "a Kweebec camp". */
    public static final String PHRASE = OWNER + "/phrase";
    public static final String STATE = OWNER + "/state";
    public static final String HELD_BY = OWNER + "/held_by";
    /** What a player can be told of a place they haven't been to, and see on its page while it's a ???. */
    public static final String[] TOLD = {STATE, HELD_BY};
    static final String INSIDE = OWNER + "/inside";
    /** True for a place below ground: a cave, a crypt, a buried ruin. Field Notes lists those apart. */
    public static final String UNDERGROUND = OWNER + "/underground";
    /** A belief only, written before name histories: what the player knew it as before it was renamed, oldest first. */
    public static final String BEFORE = OWNER + "/once_called";
    /** Ids of the names we write for Proscenium start so, apart from names other mods give its places. */
    static final String OURS = "pro#";

    /** A building or a site, as Proscenium has it now. */
    public static final class Place {
        public final String id;
        /** As a sentence says it: "a Kweebec camp", "the Waking Chamber". */
        public final String name;
        /** As a heading: "Kweebec Camp". */
        public final String title;
        public String kind;
        /** Where it stands, or null: a site has no position of its own. */
        public Map<String, Object> at;
        public List<String> state = new ArrayList<>();
        public String heldBy;
        /** What's in it, one name for each thing: "bench", "bench", "statue". */
        public List<String> inside = new ArrayList<>();
        /** The site it belongs to, or null. */
        public Place site;
        /** Names given it, oldest first: by a quest, a faction, an operator. Its title is the newest. */
        public List<Given> given = new ArrayList<>();
        /** Below ground, by Proscenium's tag. */
        public boolean underground;
        /** How far Proscenium's record of it can be trusted: {@code full}, {@code outline} or {@code derived}; null for unknown. */
        public String detail;

        public Place(String id, String name, String title) {
            this.id = id;
            this.name = name;
            this.title = title;
        }
    }

    /** A name a place was given: what, by whom, and when (epoch milliseconds, which tells one from another). */
    public static final class Given {
        public final String name;
        public final String by;
        public final long at;

        public Given(String name, String by, long at) {
            this.name = name;
            this.by = by == null || by.isEmpty() ? "operator" : by;
            this.at = at;
        }
    }

    private final Knowledge k;

    public Places(Knowledge k) {
        this.k = k;
    }

    /** The place's subject, or null for an id that can't be one. */
    public static SubjectRef ref(String id) {
        try {
            return new SubjectRef(Kind.PLACE, OWNER + "/" + id);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static boolean ours(SubjectRef ref) {
        return ref.kind() == Kind.PLACE && OWNER.equals(ref.owner());
    }

    private static Source seen(Knowledge k) {
        return new Source(SourceType.EXPERIENCE, null, "trusted", k.now());
    }

    /** A position as notes keep it. */
    public static Map<String, Object> at(String world, double x, double y, double z) {
        Map<String, Object> m = new TreeMap<>();
        m.put("world", world);
        m.put("x", x);
        m.put("y", y);
        m.put("z", z);
        return m;
    }

    /** Writes what's true of a place, in Proscenium's name; its site's too. Returns its subject, or null for an unusable id. */
    public Subject truth(Place p) {
        SubjectRef ref = ref(p.id);
        if (ref == null) return null;
        Map<String, Object> facts = new TreeMap<>();
        facts.put(NAME, p.title);
        facts.put(PHRASE, p.name);
        if (p.kind != null) facts.put(KIND, words(p.kind));
        if (p.at != null) facts.put("located", p.at);
        if (!p.state.isEmpty()) facts.put(STATE, list(p.state));
        if (p.heldBy != null) facts.put(HELD_BY, holder(p.heldBy));
        if (p.underground) facts.put(UNDERGROUND, true);
        k.provided(OWNER, ref, facts);
        Subject s = k.store().subject(ref);
        if (s != null && names(s, p)) k.store().saveSubject(s);
        Subject site = p.site == null ? null : truth(p.site);
        SubjectRef in = site == null || site.ref.equals(ref) ? null : site.ref;
        // Under its site; but a building put under its own region, its site being in another (standsIn), stays there.
        boolean ourParent = s != null && s.parent != null && ours(s.parent);
        boolean move = s != null && (in != null ? !in.equals(s.parent) && (s.parent == null || ourParent) : ourParent);
        if (move) {
            s.parent = in;
            k.store().saveSubject(s);
        }
        return s;
    }

    /**
     * A building is listed under its site only when the site is in the region the building stands in; else under that
     * region. A site whose buildings lie far apart (a quest's places, say) would otherwise pull a building into a region
     * it isn't in. One with no site, as when its site turned out to be only a grouping, goes from under a place of ours
     * to its region.
     */
    private void standsIn(String player, Subject s, Place p) {
        SubjectRef site = p.site == null ? null : ref(p.site.id);
        Subject of = site == null || site.equals(s.ref) ? null : k.store().subject(site);
        boolean none = site == null && (s.parent == null || ours(s.parent));
        SubjectRef here = of == null && !none ? null : k.regionOf(player);
        if (here == null || k.store().subject(here) == null) return;
        SubjectRef want = none || of.parent != null && !of.parent.equals(here) ? here : site;
        if (want.equals(s.parent)) return;
        s.parent = want;
        k.store().saveSubject(s);
    }

    /**
     * Its names as Proscenium has them, into its name history (CONTRACT.md §12.7): what it is ("Kweebec Camp", described)
     * while nobody has named it, and each name given it, one current per giver. A given name Proscenium no longer has is
     * ended. Whether anything changed.
     */
    private boolean names(Subject s, Place p) {
        long now = k.now().tick;
        List<NameEntry> write = new ArrayList<>();
        if (p.given.isEmpty()) {
            NameEntry d = null;
            int n = 0;
            for (NameEntry x : s.nameHistory()) {
                if (!x.id.startsWith(OURS + "d")) continue;
                n++;
                if (x.current()) d = x;
            }
            if (d == null || !p.title.equals(d.name)) {
                write.add(new NameEntry(OURS + "d" + (n + 1), p.title, NameEntry.DESCRIBED, OWNER, now, null, null, null, null));
            }
        }
        Set<String> now2 = new HashSet<>();
        String newest = null;
        for (Given g : p.given) {
            String id = OURS + "g" + g.at;
            now2.add(id);
            newest = id;
            if (s.nameEntry(id) == null) write.add(new NameEntry(id, g.name, NameEntry.GIVEN, g.by, now, null, null, null, null));
        }
        boolean changed = !write.isEmpty() && k.nameHistory().write(s, write);
        for (NameEntry x : new ArrayList<>(s.nameHistory())) {
            if (x.id.startsWith(OURS + "g") && x.current() && !now2.contains(x.id)) changed |= k.nameHistory().end(s, x.id, now, newest, "renamed");
        }
        return changed;
    }

    /** Whether a place lies below ground: Proscenium's tag, or any mod's fact {@code <mod>/underground} saying so. */
    public static boolean underground(Subject s) {
        if (s == null) return false;
        for (Map.Entry<String, Object> f : s.current().facts.entrySet()) {
            if (f.getKey().endsWith("/underground") && Boolean.TRUE.equals(f.getValue())) return true;
        }
        return false;
    }

    /**
     * Whether a name is one we write for a place of Proscenium's for what it is ("Kweebec Camp"), while nobody has named
     * it: generic, not history. Any other name leads over it, and it's never a former name (PLACES-CLUSTER2.md section 2).
     */
    public static boolean generic(NameEntry n) {
        return n.id.startsWith(OURS + "d");
    }

    /** Whether a name is the one we write for a place of Proscenium's for what it is, and it's still its name. */
    public static boolean describedNow(NameEntry n) {
        return n.id.startsWith(OURS + "d") && n.current();
    }

    /** A player walked into a place: they see it as it is, and that's a visit, the first or not. */
    public void entered(String player, Place p) {
        seen(player, p);
        for (Place at = p; at != null; at = at.site) {
            SubjectRef ref = ref(at.id);
            if (ref != null) k.deed(player, ref, Knowledge.VISITED);
        }
    }

    /** A player is inside a place: they've met it and been there, and see it as it is. Harmless when said again. */
    public void seen(String player, Place p) {
        k.asOne(player, () -> {
            Subject s = truth(p);
            if (s == null) return;
            if (p.site != null) know(player, p.site, p.at);
            know(player, p, p.at);
            standsIn(player, s, p);
        });
    }

    private void know(String player, Place p, Map<String, Object> at) {
        SubjectRef ref = ref(p.id);
        Source from = seen(k);
        Entry e = k.store().player(player).entry(ref);
        if (e != null && e.identity != Identity.KNOWN) k.identifyAs(player, ref, from);
        k.importFact(player, ref, "encountered", true, from);
        k.importFact(player, ref, "visited", true, from);
        // A site is where its first building they came to is: it has no one spot.
        Entry now = k.store().player(player).entry(ref);
        if (at != null && (p.at != null || now.belief("located") == null)) k.importFact(player, ref, "located", at, from);
        k.nameHistory().seen(player, ref, from, true); // a place's name is shown on coming in
        confirmTold(k, player, ref);
        if (p.kind != null) k.importFact(player, ref, KIND, words(p.kind), from);
        // A rough record, worked out from its blocks, can't say what's in it.
        set(player, ref, INSIDE, p.inside.isEmpty() || "derived".equals(p.detail) ? null : counted(p.inside), from);
        set(player, ref, STATE, p.state.isEmpty() ? null : list(p.state), from);
        set(player, ref, HELD_BY, p.heldBy == null ? null : holder(p.heldBy), from);
        Auras.seen(k, player, ref);
    }

    /** A fact a player can see for themselves now: what isn't so any more goes from their notes. */
    private void set(String player, SubjectRef ref, String fact, Object value, Source from) {
        Entry e = k.store().player(player).entry(ref);
        if (value != null) k.importFact(player, ref, fact, value, from);
        else if (e != null && e.belief(fact) != null) k.revoke(player, ref, fact);
    }

    /**
     * A site that's only a grouping (Proscenium's tag), which an older build made a place: it leaves the notes, kept as
     * anything gone from the game is, and what was under it goes where the site was until somebody walks in (standsIn).
     * Whether there was one to retire.
     */
    public boolean ungroup(String id) {
        SubjectRef ref = ref(id);
        Subject s = ref == null ? null : k.store().subject(ref);
        if (s == null || s.status() != SubjectStatus.PRESENT) return false;
        for (Subject c : new ArrayList<>(k.store().subjects())) {
            if (!ref.equals(c.parent)) continue;
            c.parent = s.parent;
            k.store().saveSubject(c);
        }
        s.setStatus(SubjectStatus.DORMANT);
        k.store().saveSubject(s);
        return true;
    }

    /** A place that's gone, or that Proscenium has forgotten: notes about it stay. */
    public void gone(String id) {
        SubjectRef ref = ref(id);
        if (ref != null && k.store().subject(ref) != null) k.provided(OWNER, ref, null);
    }

    /** How much farther off a place below ground counts as, in blocks: a walk to a door, before a dig to a cave. */
    static final double BELOW = 400;

    /** Whether a player has been to a place, by their entry for it (null for none). */
    public static boolean visited(Entry e) {
        return e != null && e.belief("visited") != null;
    }

    /**
     * Of some places, the nearest the player hasn't been to; when they've been to them all, the nearest. Null for none.
     * One below ground is picked only when nothing above it is within {@link #BELOW} blocks more.
     */
    public Place nearest(String player, List<Place> of, double x, double z) {
        Place best = null;
        double near = 0;
        boolean fresh = false;
        for (Place p : of) {
            SubjectRef ref = p.at == null ? null : ref(p.id);
            if (ref == null) continue;
            Entry e = k.store().player(player).entry(ref);
            boolean unseen = !visited(e);
            double d = away(p, x, z) + (p.underground ? BELOW : 0);
            if (best != null && (unseen != fresh ? fresh : d >= near)) continue;
            best = p;
            near = d;
            fresh = unseen;
        }
        return best;
    }

    /** How far off a place is, over the ground. */
    public static double away(Place p, double x, double z) {
        return Math.hypot(Obj.num(p.at, "x", 0) - x, Obj.num(p.at, "z", 0) - z);
    }

    /** Which of the eight ways a place lies, as a language key's last word: north is towards lower z, east towards higher x. */
    public static String way(Place p, double x, double z) {
        double turn = Math.toDegrees(Math.atan2(Obj.num(p.at, "x", 0) - x, z - Obj.num(p.at, "z", 0)));
        return WAYS[(int) Math.round((turn + 360) / 45) % 8];
    }

    /** Which of the eight ways {@code to} lies from {@code from}, as a language key's last word. */
    public static String way(double fx, double fz, double tx, double tz) {
        double turn = Math.toDegrees(Math.atan2(tx - fx, fz - tz));
        return WAYS[(int) Math.round((turn + 360) / 45) % 8];
    }

    /**
     * What a player was told a place is called: {@code {name, by, marked}}. Bookkeeping (a {@code name:} fact), never a
     * line of its own: a told name isn't one of the place's own names, only the player's belief (PLACES-CLUSTER2.md 2a).
     */
    public static final String TOLD_NAME = NameHistory.KNOWS + "told";
    /** Which way a place lies, as the player was told it once, in the server's words (PLACES-CLUSTER2.md section 3). */
    public static final String DIRECTION = NameHistory.KNOWS + "direction";

    /**
     * A teller tells a player of a place (PLACES-CLUSTER2.md 2a): its name, and perhaps where it is, marked on their map.
     * One they haven't found is a ??? that has that name. Walking in confirms the name if Proscenium has it, else keeps it
     * as told, and confirms or corrects the position. The marker is the player's own: it stays, and they can switch it off.
     * {@code by}: the teller, in words. Null when told, else why not.
     */
    public static String tell(Knowledge k, String player, SubjectRef ref, String name, String by, String tellerId, Map<String, Object> at, boolean mark) {
        return tell(k, player, ref, name, by, new hledjolf.knowitall.api.Source("hearsay", tellerId, "trusted"),
            new Source(SourceType.HEARSAY, tellerId, "trusted", k.now()), at, mark);
    }

    /**
     * The same, from any teller: {@code name} null tells only where it is; {@code by} null names the teller by the
     * source's id when the page is drawn. {@code api} and {@code from} are the same source.
     */
    static String tell(Knowledge k, String player, SubjectRef ref, String name, String by, hledjolf.knowitall.api.Source api, Source from,
        Map<String, Object> at, boolean mark) {
        Subject s = ref == null ? null : k.store().subject(ref);
        if (s == null || s.status() != SubjectStatus.PRESENT || ref.kind() != Kind.PLACE) return "there's no such place";
        String said = name == null ? null : NameHistory.ownName(name);
        if (name != null && said == null) return "that name can't be shown";
        if (mark && at == null) return "a place is marked only where it's said to be, and nobody knows where that is";
        Entry e = k.store().player(player).entry(ref);
        if (e == null && !k.createUnknown(player, ref.text(), ours(ref) ? null : "knowitall.places.heard", api).ok())
            return "it can't be put in their notes";
        Map<String, Object> told = new TreeMap<>();
        if (said != null) told.put("name", said);
        if (by != null) told.put("by", by);
        if (from.id != null) told.put("byId", from.id);
        told.put("marked", mark);
        k.importPlain(player, ref, TOLD_NAME, told, from);
        if (at != null) k.importPlain(player, ref, "located", at, from);
        if (mark) k.store().saveMarker(player, ref.text(), true);
        return null;
    }

    /** Which way a place lies, said to a player once: kept in its entry, and never sharpened as they get closer. */
    public static void directionTold(Knowledge k, String player, SubjectRef ref, String text, String tellerId) {
        Entry e = k.store().player(player).entry(ref);
        Belief b = e == null ? null : e.belief(DIRECTION);
        if (e == null || text == null || (b != null && !b.said().isEmpty())) return;
        k.importPlain(player, ref, DIRECTION, text, new Source(SourceType.HEARSAY, tellerId, "trusted", k.now()));
    }

    /** Walking in: a told name Proscenium has given the place too is confirmed, and goes; one it hasn't stays, as told. */
    private static void confirmTold(Knowledge k, String player, SubjectRef ref) {
        Entry e = k.store().player(player).entry(ref);
        Belief b = e == null ? null : e.belief(TOLD_NAME);
        Map<String, Object> told = b == null || b.said().isEmpty() ? null : Obj.map(b.value());
        Subject s = k.store().subject(ref);
        if (told == null || s == null || !(told.get("name") instanceof String)) return;
        for (NameEntry n : s.nameHistory()) {
            if (n.current() && n.source.equals(NameEntry.GIVEN) && n.name instanceof String && ((String) n.name).trim().equalsIgnoreCase(String.valueOf(told.get("name")))) {
                k.revoke(player, ref, TOLD_NAME);
                return;
            }
        }
    }

    private static final String[] WAYS = {"north", "north_east", "east", "south_east", "south", "south_west", "west", "north_west"};

    /** What a ??? says of a place the player hasn't been to: what it is. */
    public static String hint(Subject s) {
        Object said = s == null ? null : s.fact(PHRASE);
        return said instanceof String ? (String) said : "a place";
    }

    /**
     * What anyone would notice from inside, of the roles Proscenium gives what's in a building: furniture, fires, wells,
     * benches, shrines, statues, signs. Walking in doesn't give away a secret door, a trap, an ambush, a lever or a chest,
     * nor is a list of torches worth reading. A role that isn't here isn't told.
     */
    private static final Set<String> NOTICED = new HashSet<>(Arrays.asList(
        "shelf", "bookshelf", "book_pile", "scroll_rack", "rack", "tool_rack", "weapon_rack", "armor_stand",
        "bed", "bedroll", "cot", "hammock", "nest", "seat", "bench", "stool", "throne",
        "table", "desk", "counter", "bar", "stall", "council_table", "dole_window",
        "hearth", "cookfire", "campfire", "brazier", "bonfire", "well", "fountain", "trough", "cistern", "basin", "cauldron", "spring",
        "workbench", "anvil", "forge", "furnace", "grindstone", "quench_trough", "bellows", "loom", "tanning_rack", "cooking_bench", "alchemy_bench",
        "arcane_bench", "armor_bench", "weapon_bench", "furniture_bench", "farming_bench", "salvage_bench", "builders_bench", "kiln", "press",
        "millstone", "saw_pit", "altar", "idol", "shrine_lamp", "offering_bowl", "relic_case", "votive_wall", "icon", "sacred_tree", "tombstone",
        "memorial_stone", "statue", "painting", "banner", "trophy", "sign", "notice_board", "bounty_post", "ranking_board", "signpost", "map",
        "ledger", "muster_roll", "bell", "drum", "horn", "instrument", "field", "garden_bed", "orchard_tree", "pen", "coop", "hive_box",
        "nursery_bed", "cart", "hitching_post", "boat", "litter"));

    /** Whether a thing of this role is seen by walking in. */
    public static boolean noticed(String role) {
        return role != null && NOTICED.contains(role.substring(role.lastIndexOf(':') + 1));
    }

    // ------------------------------------------------------------------ words

    private Object holder(String faction) {
        return holder(k, faction);
    }

    /**
     * Who holds a place, as notes keep it: the people of that name, else the common people of it ("trork" is the Common
     * Trorks), else the faction in words. A people's own reference stays itself.
     */
    static Object holder(Knowledge k, String faction) {
        String f = faction.trim();
        SubjectRef asIs = SubjectRef.parse(f);
        if (asIs != null && asIs.kind() == Kind.PEOPLE) return asIs.text();
        for (String id : new String[] {"people:" + f, "people:" + Knowledge.SELF + "/common_" + words(f).replace(' ', '_').toLowerCase(java.util.Locale.ROOT)}) {
            SubjectRef people = SubjectRef.parse(id);
            if (people != null && k.store().subject(people) != null) return people.text();
        }
        return words(f);
    }

    /**
     * Whether a place is lived in, and by whom, as somebody tells it (a questgiver, a bartender, a rumour, a book): put the
     * way a visit puts it, so that what was said and what is seen agree. A state is a list of Proscenium's flags
     * ("inhabited", "proscenium:cleared") or plain words, or one of them; a holder a people's reference or a faction's id.
     * Anything else, of these or of any other fact, is kept as it was said.
     */
    public static Object told(Knowledge k, SubjectRef ref, String fact, Object value) {
        if (!ours(ref)) return value;
        if (fact.equals(STATE)) {
            List<String> flags = new ArrayList<>();
            if (value instanceof String) flags.add(((String) value).trim().toLowerCase(java.util.Locale.ROOT));
            else if (!(value instanceof List)) return value;
            else {
                for (Object o : (List<?>) value) {
                    if (!(o instanceof String)) return value;
                    flags.add(((String) o).trim().toLowerCase(java.util.Locale.ROOT));
                }
            }
            return list(flags);
        }
        if (fact.equals(HELD_BY) && value instanceof String && !((String) value).trim().isEmpty()) return holder(k, (String) value);
        return value;
    }

    private static List<Object> list(List<String> flags) {
        List<Object> out = new ArrayList<>();
        for (String f : flags) out.add(words(f).equals("inhabited") ? "lived in" : words(f));
        Collections.sort(out, (a, b) -> String.valueOf(a).compareTo(String.valueOf(b)));
        return out;
    }

    /** {@code proscenium:sealed_door} is "sealed door". */
    static String words(String id) {
        return id.substring(Math.max(id.lastIndexOf(':'), id.lastIndexOf('/')) + 1).replace('_', ' ');
    }

    private static final String[] NUMBERS = {"no", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve"};

    /** "A statue, four benches and a brazier": the rarest first, as what a person would remember. */
    static String counted(List<String> things) {
        Map<String, Integer> n = new LinkedHashMap<>();
        for (String t : things) {
            String name = t.trim();
            if (!name.isEmpty()) n.merge(name, 1, Integer::sum);
        }
        List<Map.Entry<String, Integer>> order = new ArrayList<>(n.entrySet());
        Collections.sort(order, (a, b) -> Integer.compare(a.getValue(), b.getValue()));
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < order.size(); i++) {
            String name = order.get(i).getKey();
            int many = order.get(i).getValue();
            if (i > 0) out.append(i == order.size() - 1 ? " and " : ", ");
            if (many == 1) out.append("aeiou".indexOf(Character.toLowerCase(name.charAt(0))) >= 0 ? "an " : "a ").append(name);
            else out.append(many < NUMBERS.length ? NUMBERS[many] : String.valueOf(many)).append(' ').append(plural(name));
        }
        return out.toString();
    }

    static String plural(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (n.endsWith("shelf")) return name.substring(0, name.length() - 1) + "ves";
        if (n.endsWith("s") || n.endsWith("x") || n.endsWith("ch") || n.endsWith("sh")) return name + "es";
        if (n.endsWith("y") && n.length() > 1 && "aeiou".indexOf(n.charAt(n.length() - 2)) < 0) return name.substring(0, name.length() - 1) + "ies";
        return name + "s";
    }
}
