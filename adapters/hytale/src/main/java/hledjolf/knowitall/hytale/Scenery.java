package hledjolf.knowitall.hytale;

import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import hledjolf.events.api.EventView;
import hledjolf.events.api.Events;
import hledjolf.events.api.Subscription;
import hledjolf.knowitall.api.Source;
import hledjolf.proscenium.api.Details;
import hledjolf.proscenium.api.LocaleInfo;
import hledjolf.proscenium.api.MarkInfo;
import hledjolf.proscenium.api.NameInfo;
import hledjolf.proscenium.api.Near;
import hledjolf.proscenium.api.Pos;
import hledjolf.proscenium.api.Proscenium;
import hledjolf.proscenium.api.SiteInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import knowitall.engine.Places;
import knowitall.id.SubjectRef;
import knowitall.json.Json;
import knowitall.json.Obj;

/**
 * Proscenium's places, when it's installed (CONTRACT.md §12.4): the only class that names it. It listens to
 * {@code proscenium.*} on CommandDeck's bus for who walks in and out and what changes, asks Proscenium what a place is, and
 * hands that to the core's {@link Places}. What players then know is core.
 * <p>The bus gives a subscriber 2 ms, so everything waits for the world's next turn.
 */
final class Scenery {
    private final KnowItAllPlugin plugin;
    /** Who is inside which building, by its id. */
    private final Map<String, Set<String>> inside = new ConcurrentHashMap<>();

    private Scenery(KnowItAllPlugin plugin) {
        this.plugin = plugin;
    }

    /** Starts listening. Null when Proscenium isn't running; a {@link LinkageError} when it isn't installed. */
    static Scenery start(KnowItAllPlugin plugin) {
        Proscenium p = Proscenium.lookup();
        Events bus = p == null ? null : Events.lookup();
        if (bus == null) return null;
        Scenery s = new Scenery(plugin);
        s.quests = plugin.installed("Hledjolf:QuestGenerator");
        Subscription sub = bus.subscribe(ConditionsBridge.OWNER, "proscenium.*", null, e -> {
            try {
                s.heard(e);
            } catch (RuntimeException | LinkageError x) {
                plugin.drops().warnOnce("an event of Proscenium's couldn't be used: " + x);
            }
        });
        if (!sub.ok()) plugin.warn("not listening to Proscenium: " + sub.code() + " " + sub.message());
        else plugin.info("Proscenium " + p.apiVersion() + ": its places go into Field Notes");
        return s;
    }

    private void heard(EventView e) {
        Map<String, Object> m = Obj.map(Json.parse(e.payloadJson()));
        if (m == null) return;
        String player = Obj.str(m, "player");
        String locale = Obj.str(m, "locale");
        String place = Obj.str(m, "place");
        switch (e.type()) {
            case "proscenium.enter":
                if (player == null || locale == null) return;
                inside.computeIfAbsent(locale, x -> ConcurrentHashMap.newKeySet()).add(player);
                see(player, locale, true);
                return;
            case "proscenium.leave": {
                Set<String> in = locale == null ? null : inside.get(locale);
                if (in != null && player != null) in.remove(player);
                return;
            }
            case "proscenium.marks_changed":
                later(e.world(), () -> changed(locale));
                return;
            case "proscenium.state":
            case "proscenium.named":
                later(e.world(), () -> changed(place));
                return;
            case "proscenium.removed":
                if (place == null) return;
                inside.remove(place);
                everywhere(wk -> wk.places.gone(place));
                return;
            default:
        }
    }

    /** Asking Proscenium about a place can take longer than a subscriber's 2 ms, so it's done once the bus has moved on. */
    private static void later(String world, Runnable act) {
        World w = world == null ? null : Universe.get().getWorld(world);
        if (w == null) act.run();
        else w.execute(act);
    }

    /** A player sees a building as it is now: they've just come in, or are there when it changes. */
    private void see(String player, String locale, boolean cameIn) {
        World w = KnowItAllPlugin.worldOf(player);
        if (w != null) w.execute(() -> seen(w, player, locale, cameIn));
    }

    /** On the world's thread. */
    void seen(World w, String player, String locale, boolean cameIn) {
        WorldKnowledge wk = plugin.of(w, player);
        Places.Place p = wk == null ? null : read(locale);
        if (p == null) return;
        List<String> groupings = groupings(locale);
        synchronized (plugin.core) {
            // A grouping an older build made a place of leaves the notes, as what's gone from the game does.
            for (String g : groupings) wk.places.ungroup(g);
            if (cameIn) wk.places.entered(player, p);
            else wk.places.seen(player, p);
        }
    }

    /** The sites a building is in that are only groupings (Proscenium's tag): none of them is a place. */
    static List<String> groupings(String locale) {
        Proscenium api = Proscenium.lookup();
        Details d = api == null ? null : api.describe(locale);
        if (d == null || d.sites() == null) return List.of();
        List<String> out = new ArrayList<>();
        for (String s : d.sites()) {
            SiteInfo site = api.site(s);
            if (site != null && grouping(site)) out.add(s);
        }
        return out;
    }

    // ---- "Somewhere to Be" --------------------------------------------------------------------------------------

    static final String QUEST = "Hledjolf:KnowItAll/showcase-somewhere-to-be";
    private static final String LOOKING = "{\"type\":\"questgenerator.step\",\"quest\":\"" + QUEST + "\",\"step\":\"find\",\"is\":\"active\"}";
    /** How far the quest looks for a place to name, in blocks. */
    private static final int AROUND = 1500;
    /** Who has been told of a place for their quest's first step, until it's over. */
    private final Set<String> told = ConcurrentHashMap.newKeySet();
    private boolean quests;
    /** Replaced by the self-test: a headless server has nobody on a quest. */
    Predicate<String> looking = p -> "TRUE".equals(ConditionsBridge.evaluate(p, LOOKING));
    BiConsumer<String, Message> say = (player, line) -> {
        PlayerRef p = Universe.get().getPlayer(UUID.fromString(player));
        if (p != null) p.sendMessage(line);
    };

    /**
     * Asked for each player every two seconds, on their world's thread: one who has just taken on "Somewhere to Be" is told
     * which way the nearest place lies that they haven't been to, and it goes into their notes as hearsay: a ???, with what
     * it is. QuestGenerator announces no quest's start, so its step is asked after.
     */
    void guide(World w, String player, double x, double y, double z) {
        if (!quests) return;
        if (!looking.test(player)) {
            told.remove(player);
            return;
        }
        Proscenium api = Proscenium.lookup();
        WorldKnowledge wk = plugin.of(w, player);
        if (api == null || wk == null || !told.add(player)) return;
        Places.Place to = nearestUnfound(w, wk, player, x, y, z);
        boolean heard;
        String way = null;
        synchronized (plugin.core) {
            SubjectRef ref = to == null ? null : Places.ref(to.id);
            heard = ref != null && wk.knowledge.createUnknown(player, ref.text(), null, new Source("hearsay", QUEST, "trusted")).ok();
            if (ref != null && to.at != null) {
                // Which way, said once as a teller would: kept in the place's entry, and never sharpened (PLACES-CLUSTER2.md 3).
                way = wk.notes.direction(player, ref, to.at, x, z, pace(w, player), FieldNotesCommand.NAMES);
                if (heard) Places.directionTold(wk.knowledge, player, ref, way, QUEST);
                var e = wk.store.player(player).entry(ref);
                var kept = e == null ? null : e.belief(Places.DIRECTION);
                if (kept != null && kept.value() instanceof String) way = (String) kept.value();
            }
        }
        if (to == null) {
            say.accept(player, Message.translation("knowitall.places.none"));
            return;
        }
        say.accept(player, Message.translation(heard ? "knowitall.places.near" : "knowitall.places.again").param("place", to.name)
            .param("direction", way == null ? "" : way));
    }

    /** The nearest of Proscenium's places to x, z that the player hasn't been to, and isn't in; null for none. */
    Places.Place nearestUnfound(World w, WorldKnowledge wk, String player, double x, double y, double z) {
        Proscenium api = Proscenium.lookup();
        if (api == null) return null;
        Pos here = new Pos((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        Set<String> in = new TreeSet<>();
        for (LocaleInfo l : api.localeAt(w.getName(), here)) in.add(l.id());
        List<Places.Place> all = new ArrayList<>();
        for (LocaleInfo l : api.locales("{\"min_integrity\":0}", new Near(w.getName(), here, AROUND, 100)).places()) {
            Places.Place p = in.contains(l.id()) || l.parent() != null || l.orphaned() ? null : read(l.id());
            if (p != null) all.add(p);
        }
        synchronized (plugin.core) {
            return wk.places.nearest(player, all, x, z);
        }
    }

    /** The same from where the player stands, as a subject of their notes (an operator's {@code op tell nearest}). On the world's thread. */
    SubjectRef nearestUnfound(WorldKnowledge wk, String player) {
        double[] at = position(wk.world, player);
        Places.Place p = at == null ? null : nearestUnfound(wk.world, wk, player, at[0], at[1], at[2]);
        SubjectRef ref = p == null ? null : Places.ref(p.id);
        synchronized (plugin.core) {
            // They've been to them all: nearest gives one of those, which is no news to anybody.
            if (ref != null && Places.visited(wk.store.player(player).entry(ref))) return null;
            return ref != null && (wk.store.subject(ref) != null || discover(wk, ref)) ? ref : null;
        }
    }

    /** The building a player stands in, as a subject of their notes, or null ({@code /fn name <new name>}). */
    SubjectRef standingIn(WorldKnowledge wk, String player) {
        for (Map.Entry<String, Set<String>> x : inside.entrySet()) {
            SubjectRef ref = x.getValue().contains(player) ? Places.ref(x.getKey()) : null;
            if (ref != null && wk.store.subject(ref) != null) return ref;
        }
        return null;
    }

    /** The game's default pace (its MovementConfig Default: base speed 5.5, at a run), in blocks a second. */
    static final double PACE = 5.5;

    /** How fast a player goes about, in blocks a second: the game's base speed at a run, which is how players walk about. */
    static double pace(World w, String player) {
        try {
            var ref = w.isInThread() ? w.getEntityStore().getRefFromUUID(UUID.fromString(player)) : null;
            var m = ref == null || !ref.isValid() ? null
                : ref.getStore().getComponent(ref, com.hypixel.hytale.server.core.entity.entities.player.movement.MovementManager.getComponentType());
            var s = m == null ? null : m.getDefaultSettings();
            if (s != null && s.baseSpeed > 0) return s.baseSpeed * (s.forwardRunSpeedMultiplier > 0 ? s.forwardRunSpeedMultiplier : 1);
        } catch (RuntimeException | LinkageError e) {
            // the game's default, below
        }
        return PACE;
    }

    /** Where a player stands, or null. On the world's thread. */
    private static double[] position(World w, String player) {
        try {
            var ref = w.isInThread() ? w.getEntityStore().getRefFromUUID(UUID.fromString(player)) : null;
            var t = ref == null || !ref.isValid() ? null
                : ref.getStore().getComponent(ref, com.hypixel.hytale.server.core.modules.entity.component.TransformComponent.getComponentType());
            return t == null || t.getPosition() == null ? null : new double[] {t.getPosition().x, t.getPosition().y, t.getPosition().z};
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** A building or a site isn't what it was: true for everyone, and seen by whoever is in it. */
    private void changed(String place) {
        if (place == null) return;
        everywhere(wk -> {
            SubjectRef ref = Places.ref(place);
            Places.Place p = ref == null || wk.store.subject(ref) == null ? null : read(place);
            if (p != null) wk.places.truth(p);
        });
        Proscenium api = Proscenium.lookup();
        SiteInfo site = api == null ? null : api.site(place);
        List<String> buildings = site == null ? List.of(place) : site.members();
        for (String b : buildings) {
            for (String player : inside.getOrDefault(b, Set.of())) see(player, b, false);
        }
    }

    private void everywhere(java.util.function.Consumer<WorldKnowledge> act) {
        for (WorldKnowledge wk : plugin.worlds()) {
            wk.world.execute(() -> {
                synchronized (plugin.core) {
                    act.accept(wk);
                }
            });
        }
    }

    /** A reference that's one of Proscenium's places: makes it a subject of this world's notes. Holds the core lock. */
    boolean discover(WorldKnowledge wk, SubjectRef ref) {
        if (!Places.ours(ref)) return false;
        Places.Place p = read(ref.id().substring(ref.id().lastIndexOf('/') + 1));
        return p != null && wk.places.truth(p) != null;
    }

    /** The smallest building a position is in, as a subject. Holds the core lock. */
    SubjectRef building(WorldKnowledge wk, Map<String, Object> at) {
        Proscenium api = Proscenium.lookup();
        String world = Obj.str(at, "world");
        if (api == null || world == null) return null;
        Pos pos = new Pos((int) Math.floor(Obj.num(at, "x", 0)), (int) Math.floor(Obj.num(at, "y", 0)), (int) Math.floor(Obj.num(at, "z", 0)));
        for (LocaleInfo l : api.localeAt(world, pos)) {
            SubjectRef ref = Places.ref(l.id());
            if (ref != null && (wk.store.subject(ref) != null || discover(wk, ref))) return ref;
        }
        return null;
    }

    /** The places a position is in, smallest first. */
    private static List<Places.Place> around(World w, int x, int y, int z) {
        List<Places.Place> out = new ArrayList<>();
        Proscenium api = Proscenium.lookup();
        if (api == null) return out;
        for (LocaleInfo l : api.localeAt(w.getName(), new Pos(x, y, z))) {
            Places.Place p = read(l.id());
            if (p != null) out.add(p);
        }
        return out;
    }

    /** The kinds of the buildings a position is in and of the sites they belong to ({@code crypt}, {@code camp}), and each one's own reference. */
    java.util.Set<String> kinds(World w, int x, int y, int z) {
        java.util.Set<String> out = new TreeSet<>();
        for (Places.Place p : around(w, x, y, z)) {
            for (Places.Place in : new Places.Place[] {p, p.site}) {
                if (in == null) continue;
                if (in.kind != null) out.add(in.kind);
                SubjectRef ref = Places.ref(in.id);
                if (ref != null) out.add(ref.text());
            }
        }
        return out;
    }

    /** Whether a position is in a building Proscenium says is below ground. */
    boolean underground(World w, int x, int y, int z) {
        for (Places.Place p : around(w, x, y, z)) {
            if (p.underground) return true;
        }
        return false;
    }

    /** What Proscenium says of a building or a site now, or null when it has no such place. */
    static Places.Place read(String id) {
        Proscenium api = Proscenium.lookup();
        Details d = api == null ? null : api.describe(id);
        if (d != null && d.locale() != null) {
            LocaleInfo l = d.locale();
            Places.Place p = place(api, id, l.name());
            p.kind = l.kind();
            p.detail = l.detail();
            for (String tag : d.tags() == null ? List.<String>of() : d.tags()) p.underground |= tag.equals("underground") || tag.endsWith(":underground");
            if (l.anchor() != null && l.anchor().at() != null) {
                Pos at = l.anchor().at();
                p.at = Places.at(l.anchor().world(), at.x(), at.y(), at.z());
            }
            if (l.state() != null) p.state = new ArrayList<>(l.state());
            p.heldBy = l.heldBy();
            for (MarkInfo m : d.marks()) {
                if (m.missing() || !Places.noticed(m.role())) continue;
                String name = api.name(m.reference(), "bare");
                p.inside.add(name == null ? m.role() : name);
            }
            for (String s : new TreeSet<>(d.sites())) {
                SiteInfo site = p.site == null ? api.site(s) : null;
                if (site != null && !grouping(site)) p.site = site(api, site);
            }
            return p;
        }
        SiteInfo s = api == null ? null : api.site(id);
        return s == null || grouping(s) ? null : site(api, s);
    }

    /** A site grouped for a quest or a test, not somewhere a player would name (Proscenium's tag): no place of ours. */
    static boolean grouping(SiteInfo s) {
        for (String tag : s.tags() == null ? List.<String>of() : s.tags()) {
            if (tag.equals("grouping") || tag.endsWith(":grouping")) return true;
        }
        return false;
    }

    private static Places.Place site(Proscenium api, SiteInfo s) {
        Places.Place p = place(api, s.id(), s.name());
        p.kind = s.kind();
        if (s.state() != null) p.state = new ArrayList<>(s.state());
        p.heldBy = s.heldBy();
        return p;
    }

    private static Places.Place place(Proscenium api, String id, String otherwise) {
        String name = api.name(id, "a");
        String title = api.name(id, "title");
        if (name == null) name = otherwise == null ? "a place" : otherwise;
        Places.Place p = new Places.Place(id, Glyphs.plain(name), Glyphs.plain(title == null ? knowitall.notes.FieldNotes.capital(name) : title));
        List<NameInfo> given = new ArrayList<>();
        try {
            List<NameInfo> g = api.givenNames(id);
            if (g != null) given.addAll(g);
        } catch (LinkageError e) {
            // a Proscenium from before given names: its title is all there is
        }
        given.sort(java.util.Comparator.comparingLong(NameInfo::at));
        for (int i = 0; i < given.size(); i++) {
            NameInfo g = given.get(i);
            if (g.name() == null || g.name().isBlank()) continue;
            // As a heading says it, like the place's title: its newest is the title.
            String said = i == given.size() - 1 && title != null ? title : knowitall.notes.FieldNotes.capital(g.name().trim());
            p.given.add(new Places.Given(Glyphs.plain(said), g.by(), g.at()));
        }
        return p;
    }
}
