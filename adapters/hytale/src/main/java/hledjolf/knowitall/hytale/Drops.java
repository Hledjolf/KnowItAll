package hledjolf.knowitall.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import hledjolf.bonus.api.Bonuses;
import hledjolf.conditions.api.BlockPos;
import hledjolf.events.api.Events;
import hledjolf.events.api.Subscription;
import hledjolf.loot.api.Loot;
import hledjolf.loot.api.Odds;
import hledjolf.loot.api.Source;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.json.Json;
import knowitall.json.Obj;
import knowitall.odds.ItemOdds;
import knowitall.odds.RuledOdds;
import org.joml.Vector3d;

/**
 * CommandDeck's side of drops (CONTRACT.md §3.4a): its {@code core.loot_dropped} event, one trial per event for its
 * actor, and its odds and bonuses for a character now. Subscribed only while a player is online, because CommandDeck
 * builds the event only while someone hears it. From CommandDeck 1.4.2 the event comes for every roll, also one that
 * gave nothing, and names the block's route and state.
 */
final class Drops {
    static final String DROPPED = "core.loot_dropped";
    static final String GAME = "hytale:";
    /**
     * Without {@code Loot.revision()} (a CommandDeck before 1.4.2), how long a cached answer is trusted: the loot caps, a
     * mod's list or an item tag can change under one fingerprint.
     */
    static final long CACHE_MS = 5 * 60 * 1000;
    static final int CACHE_MAX = 512;
    /** How long an answer shown to a player is reused (Field Notes asks for the same source many times per page). */
    static final long SHOWN_MS = 1000;

    /** One final drop, as the event gives it, with bare game ids. */
    static final class Dropped {
        String kind;
        String id;
        /** For a block: {@code breaking}, {@code soft}, {@code harvest} or {@code tool} (a tool that changed its state). */
        String route;
        /** For a block: its state, as CommandDeck names it. */
        String state;
        /** Absent when no list was rolled: a block's own item, or a role with no drop list. */
        String list;
        boolean swapped;
        int[] pos;
        String actor;
        /** The mod that rolled the list, for a list source. */
        String owner;
        Map<String, Long> items;
        String fingerprint;
    }

    private static final class Timed {
        final RuledOdds odds;
        final long at;

        Timed(RuledOdds odds, long at) {
            this.odds = odds;
            this.at = at;
        }
    }

    private final KnowItAllPlugin plugin;
    private final Observers observers;
    private Subscription subscription;
    /** Test runs only: stay subscribed with nobody online. */
    volatile boolean hold;
    /** Odds by source, list, fingerprint and CommandDeck's loot revision. Guarded by itself. */
    private final Map<String, RuledOdds> cache = new LinkedHashMap<>();
    /** Odds shown lately, by player, source and action. Guarded by itself. */
    private final Map<String, Timed> shown = new HashMap<>();
    /** The entity tags the game gives each role, from the last one that died: loot rules can ask for them. */
    private final Map<String, Set<String>> roleTags = new ConcurrentHashMap<>();
    private final Set<String> warned = ConcurrentHashMap.newKeySet();

    Drops(KnowItAllPlugin plugin, Observers observers) {
        this.plugin = plugin;
        this.observers = observers;
    }

    void warnOnce(String message) {
        if (warned.size() < 64 && warned.add(message)) plugin.warn(message);
    }

    private static Loot loot() {
        try {
            return Loot.lookup();
        } catch (LinkageError e) {
            return null; // a CommandDeck without loot rules (before 1.4.1)
        }
    }

    /** Whether drops are announced now. */
    synchronized boolean listening() {
        return subscription != null && subscription.ok();
    }

    /** Subscribes while anyone is online. Called about once a second. */
    void check() {
        boolean want = hold || Universe.get().getPlayerCount() > 0;
        if (want != listening()) listen(want);
    }

    synchronized void listen(boolean want) {
        if (!want) {
            if (subscription != null) subscription.cancel();
            subscription = null;
            return;
        }
        Events bus;
        try {
            bus = Events.lookup();
        } catch (LinkageError e) {
            bus = null;
        }
        if (bus == null || loot() == null) {
            warnOnce("CommandDeck 1.4.2 or later isn't running: drops aren't counted");
            return;
        }
        subscription = bus.subscribe(ConditionsBridge.OWNER, DROPPED, null, e -> {
            String world = e.world();
            String payload = e.payloadJson();
            World w = world == null ? null : Universe.get().getWorld(world);
            // Counted after the bus has moved on: a player's first drop from something teaches many facts, which can
            // take longer than a subscriber's 2 ms.
            if (w != null) w.execute(() -> {
                try {
                    dropped(world, payload);
                } catch (RuntimeException x) {
                    warnOnce("a drop couldn't be counted: " + x);
                }
            });
        });
        if (!subscription.ok()) warnOnce("not subscribed to " + DROPPED + ": " + subscription.code() + " " + subscription.message());
    }

    /** {@code hytale:Rock_Stone} to {@code Rock_Stone}; another namespace is kept. */
    static String bare(String id) {
        return id != null && id.startsWith(GAME) ? id.substring(GAME.length()) : id;
    }

    private static String full(String id) {
        return id == null ? null : id.indexOf(':') >= 0 ? id : GAME + id;
    }

    static Dropped read(String payloadJson) {
        Map<String, Object> m = Obj.map(Json.parse(payloadJson));
        Map<String, Object> src = Obj.map(m, "source");
        Dropped d = new Dropped();
        d.kind = Obj.str(src, "kind", "");
        d.id = bare(Obj.str(src, "id"));
        d.route = Obj.str(src, "route");
        d.state = Obj.str(src, "state");
        d.list = bare(Obj.str(m, "list"));
        d.swapped = Obj.bool(m, "list_swapped", false);
        List<Object> p = Obj.list(m, "position");
        if (p.size() == 3) d.pos = new int[] {((Number) p.get(0)).intValue(), ((Number) p.get(1)).intValue(), ((Number) p.get(2)).intValue()};
        d.actor = Obj.str(m, "actor");
        d.owner = Obj.str(m, "owner");
        d.fingerprint = Obj.str(m, "fingerprint", "");
        d.items = new TreeMap<>();
        for (Object o : Obj.list(m, "stacks")) {
            List<Object> s = Obj.list(o);
            if (s == null || s.size() != 2 || !(s.get(0) instanceof String) || !(s.get(1) instanceof Number)) continue;
            d.items.merge(bare((String) s.get(0)), ((Number) s.get(1)).longValue(), Long::sum);
        }
        return d;
    }

    /**
     * One drop: a trial for its actor. A container's drop has no actor (it's filled with the world; {@link Containers}
     * counts it when opened). A list a mod rolled has no source of its own: CustomAffordances' count against the block
     * ({@link Affordances}), any other mod reports its yield.
     */
    void dropped(String world, String payloadJson) {
        Dropped d = read(payloadJson);
        if (d.actor == null || d.id == null) return;
        World w = world == null ? null : Universe.get().getWorld(world);
        if (w == null) return;
        if (d.kind.equals("block")) observers.blockDropped(w, d);
        else if (d.kind.equals("mob")) observers.mobDropped(w, d);
        else if (d.kind.equals("list") && observers.affordances != null && Affordances.MOD.equals(d.owner)) observers.affordances.found(w, d);
    }

    void tags(String role, Set<String> tags) {
        roleTags.put(role, tags);
    }

    // ---- odds -------------------------------------------------------------------------------------------------

    /** CommandDeck's source for a subject and action, or null when the loot rules don't reach it (or can't name its list). */
    private Source source(SubjectRef subject, String action, String list, String state, String world, int[] pos) {
        Source s;
        if (subject.kind() == Kind.CREATURE && action.equals("kill")) {
            s = Source.mob(full(subject.id()), full(list)).withTags(roleTags.getOrDefault(subject.id(), Set.of()));
        } else if (subject.kind() == Kind.BLOCK) {
            String route = action.equals("break") ? "breaking" : action.equals("soft") || action.equals("harvest") ? action : null;
            if (route == null) return null;
            s = Source.block(full(subject.id()), route, full(list)).withState(state == null ? GAME + "default" : state);
        } else {
            return null;
        }
        return pos == null ? s : s.at(world, new BlockPos(pos[0], pos[1], pos[2]));
    }

    private RuledOdds ask(Source s, String actor) {
        Loot l = loot();
        if (l == null) return null;
        Odds o = l.odds(s, actor);
        if (o == null || o.partial()) return null;
        Map<String, ItemOdds> items = new TreeMap<>();
        Set<String> gated = new TreeSet<>();
        for (Odds.Item i : o.items()) {
            if (i.gated()) gated.add(bare(i.item()));
            else items.put(bare(i.item()), new ItemOdds(bare(i.item()), i.chance(), i.mean(), clamp(i.min()), clamp(i.max())));
        }
        return new RuledOdds(o.fingerprint(), bare(o.list()), items, gated);
    }

    private static int clamp(long n) {
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE, n));
    }

    /**
     * What moves the odds without moving the fingerprint (a loot cap, a mod's list, a tag's entries): CommandDeck's loot
     * revision. Asked every time, never kept. Before 1.4.2, the five minutes a cached answer was trusted for.
     */
    private static long revision() {
        Loot l = loot();
        try {
            if (l != null) return l.revision();
        } catch (LinkageError e) {
            // a CommandDeck before 1.4.2
        }
        return -(System.currentTimeMillis() / CACHE_MS);
    }

    private static String key(Source s, String fingerprint, long revision) {
        return s.kind() + "|" + s.id() + "|" + s.state() + "|" + s.route() + "|" + s.list() + "|" + fingerprint + "|" + revision;
    }

    /** Keeps an answer. One that differs from what its key gave before means something outside it changed: start over. */
    private void keep(Source s, RuledOdds o, long revision) {
        if (o == null || o.fingerprint.isEmpty()) return;
        synchronized (cache) {
            String k = key(s, o.fingerprint, revision);
            RuledOdds had = cache.remove(k);
            if (had != null && !had.same(o)) cache.clear();
            cache.put(k, o);
            if (cache.size() > CACHE_MAX) cache.remove(cache.keySet().iterator().next());
        }
    }

    /**
     * The actor's odds behind a drop with this fingerprint: from the cache, else asked once. Null for {@code ""} (the
     * base odds apply) or when they can't be had.
     */
    RuledOdds behind(World w, String actor, SubjectRef subject, String action, String ownList, String state, int[] pos, String fingerprint) {
        if (fingerprint == null || fingerprint.isEmpty()) return null;
        Source s = source(subject, action, ownList, state, w.getName(), pos);
        if (s == null) return null;
        long revision = revision();
        synchronized (cache) {
            RuledOdds kept = cache.get(key(s, fingerprint, revision));
            if (kept != null) return kept;
        }
        RuledOdds o = ask(s, actor);
        keep(s, o, revision);
        // Another fingerprint: the rules in force moved between the drop and now (a gate this very drop opened). These
        // odds aren't the drop's, so it weighs 1.
        return o == null || !o.fingerprint.equals(fingerprint) ? null : o;
    }

    /** The actor's odds now, asked afresh. Null when they can't be had. */
    RuledOdds at(World w, String actor, SubjectRef subject, String action, String ownList, String state, int[] pos) {
        Source s = source(subject, action, ownList, state, w.getName(), pos);
        RuledOdds o = s == null ? null : ask(s, actor);
        if (o != null) keep(s, o, revision());
        return o;
    }

    /** Test runs only: the next drop asks for its odds again. */
    void forgetOdds() {
        synchronized (cache) {
            cache.clear();
        }
    }

    /** The player, if they're online in this world and we're on its thread: odds are answered there. */
    private static int[] where(World w, String player) {
        if (!w.isInThread()) return null;
        PlayerRef p;
        try {
            p = Universe.get().getPlayer(UUID.fromString(player));
        } catch (IllegalArgumentException e) {
            return null;
        }
        Ref<EntityStore> ref = p == null ? null : p.getReference();
        if (ref == null || !ref.isValid()) return null;
        Store<EntityStore> store = ref.getStore();
        if (store.getExternalData().getWorld() != w) return null;
        TransformComponent t = store.getComponent(ref, TransformComponent.getComponentType());
        if (t == null || t.getPosition() == null) return null;
        Vector3d v = t.getPosition();
        return new int[] {(int) Math.floor(v.x), (int) Math.floor(v.y), (int) Math.floor(v.z)};
    }

    /** For Field Notes: what the source gives this player where they stand now. Null when they're away. */
    RuledOdds now(World w, String player, SubjectRef subject, String action, String list) {
        try {
            int[] pos = where(w, player);
            if (pos == null) return null;
            String k = player + "|" + subject.text() + "|" + action;
            long t = System.currentTimeMillis();
            synchronized (shown) {
                Timed had = shown.get(k);
                if (had != null && t - had.at < SHOWN_MS) return had.odds;
            }
            RuledOdds o = at(w, player, subject, action, list, null, pos);
            synchronized (shown) {
                if (shown.size() >= CACHE_MAX) shown.clear();
                shown.put(k, new Timed(o, t));
            }
            return o;
        } catch (RuntimeException | LinkageError e) {
            warnOnce("odds for " + subject.text() + " couldn't be asked: " + e);
            return null;
        }
    }

    /** The player's own bonus on how much a source gives (skills, buffs), as a fraction. */
    double bonus(World w, String player, SubjectRef subject, String action, String list) {
        try {
            int[] pos = where(w, player);
            Source s = pos == null ? null : source(subject, action, list, null, w.getName(), pos);
            Bonuses b = s == null ? null : Bonuses.lookup();
            if (b == null) return 0;
            Map<String, List<String>> facts = new HashMap<>();
            facts.put("source_kind", List.of(s.kind().name().toLowerCase(java.util.Locale.ROOT)));
            facts.put("source", List.of(s.id()));
            if (s.list() != null) facts.put("list", List.of(s.list()));
            if (s.route() != null) facts.put("route", List.of(s.route()));
            if (!s.tags().isEmpty()) facts.put("source_tags", List.copyOf(s.tags()));
            return b.bonus("core:loot_quantity", player, facts, w.getName(), s.pos()).value();
        } catch (RuntimeException | LinkageError e) {
            warnOnce("bonuses for " + subject.text() + " couldn't be asked: " + e);
            return 0;
        }
    }
}
