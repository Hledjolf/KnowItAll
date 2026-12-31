package hledjolf.knowitall.hytale;

import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import customaffordances.core.events.AffordanceEvent;
import customaffordances.core.outcome.Outcome;
import customaffordances.hytale.api.CustomAffordancesApi;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import knowitall.id.SubjectRef;
import knowitall.sidecar.Sidecars;
import knowitall.sidecar.Where;

/**
 * CustomAffordances' verbs (CONTRACT.md §7 and §11.3), when it's installed. The only class that names it: nothing here
 * loads without it.
 * <ul>
 * <li><b>The outcome {@code Hledjolf:KnowItAll/recover_lore}:</b> a Browse, an Examine or a Pay respects that teaches
 * something.</li>
 * <li><b>Trials:</b> each completed interaction with a block is one trial of it, action {@code affordance:<verb>}. What
 * it gave comes as {@code core.loot_dropped} with a list source and CustomAffordances as owner, on either side of the
 * completion; with none, it gave nothing. Not trials: putting something on a shelf or taking it back; a block with
 * nothing to roll (used up, or placed by a player: {@code outcome} null); and an interaction through a quest's own
 * binding, whose find is the quest's.</li>
 * <li><b>Books on shelves:</b> {@link Shelves}.</li>
 * </ul>
 */
final class Affordances {
    static final String MOD = "Hledjolf:CustomAffordances";
    static final String OUTCOME = "Hledjolf:KnowItAll/recover_lore";
    /** Ticks a press's find may take to arrive (the bus delays a burst) before the press counts as finding nothing. */
    static final long FIND_WAIT = 40;

    private final KnowItAllPlugin plugin;
    final Shelves shelves;

    /** A completed interaction waiting for what it gave. */
    private static final class Press {
        final String actor;
        final SubjectRef block;
        final String verb;
        final int[] pos;
        final long tick;

        Press(String actor, SubjectRef block, String verb, int[] pos, long tick) {
            this.actor = actor;
            this.block = block;
            this.verb = verb;
            this.pos = pos;
            this.tick = tick;
        }
    }

    private static final class Find {
        final Drops.Dropped drop;
        final long tick;

        Find(Drops.Dropped drop, long tick) {
            this.drop = drop;
            this.tick = tick;
        }
    }

    /** Per world name; each list only touched on its world's thread. */
    private final Map<String, List<Press>> presses = new ConcurrentHashMap<>();
    private final Map<String, List<Find>> finds = new ConcurrentHashMap<>();

    private Affordances(KnowItAllPlugin plugin) {
        this.plugin = plugin;
        this.shelves = new Shelves(plugin);
    }

    /** Registers with CustomAffordances, or returns null when it isn't there. */
    static Affordances start(KnowItAllPlugin plugin) {
        if (!CustomAffordancesApi.capabilities().contains("outcomes")) return null;
        Affordances a = new Affordances(plugin);
        if (!CustomAffordancesApi.registerOutcome(OUTCOME, a::recover)) plugin.warn("CustomAffordances refused the outcome " + OUTCOME);
        if (CustomAffordancesApi.capabilities().contains("listen")) CustomAffordancesApi.listen(a::heard);
        plugin.info("CustomAffordances " + CustomAffordancesApi.apiVersion() + ": " + OUTCOME + " registered");
        return a;
    }

    // ---- recovering lore ----------------------------------------------------------------------------------------

    /** On the block's world thread, under CustomAffordances' lock: answers at once. */
    Outcome.Result recover(Outcome.Context c) {
        World w = c.target == null ? null : Universe.get().getWorld(c.target.world);
        WorldKnowledge wk = plugin.of(w, c.actor);
        if (wk == null || c.actor == null) return Outcome.Result.nothing();
        Object topic = c.args == null ? null : c.args.get("topic");
        SubjectRef block = block(c.target.type);
        SubjectRef place = Containers.place(w, UUID.fromString(c.actor));
        Where.Spot spot = plugin.surroundings.spot(w, c.actor, c.target.x, c.target.y, c.target.z);
        Sidecars.Recovered r;
        synchronized (plugin.core) {
            if (place != null) wk.knowledge.adapterSubject(place, HytaleCatalogue.GAME, "server.map.region." + place.id(), null);
            long seed = wk.knowledge.now().wall ^ c.actor.hashCode();
            r = wk.sidecars.recover(c.actor, block, place, spot, topic instanceof String ? (String) topic : null, seed);
            if (r == null) return Outcome.Result.nothing();
            if (r.kind.equals("book")) {
                SubjectRef book = r.ref;
                w.execute(() -> Books.show(plugin, w, wk, c.actor, book, false, r.drawn));
            }
        }
        String words = FieldNotesCommand.name(null, "knowitall.recover." + r.kind);
        return Outcome.Result.ok(words.replace("{thing}", FieldNotesCommand.name(r.ref, r.names)));
    }

    private static SubjectRef block(String type) {
        BlockType t = type == null ? null : BlockType.getAssetMap().getAsset(Drops.bare(type));
        return t == null ? null : Observers.block(t);
    }

    // ---- trials -------------------------------------------------------------------------------------------------

    void heard(AffordanceEvent e) {
        shelves.heard(e);
        if (e.item != null) return; // a book put on a shelf or taken back: nothing was looked for
        World here = e.type == AffordanceEvent.Type.COMPLETED && e.actor != null && e.target != null && e.verb != null
            && Surroundings.LOOKING.contains(e.verb) ? Universe.get().getWorld(e.target.world) : null;
        if (here != null) {
            here.execute(() -> {
                WorldKnowledge wk = plugin.of(here, e.actor);
                if (wk != null) plugin.surroundings.look(here, wk, e.actor, block(e.target.type), e.target.x, e.target.y, e.target.z);
            });
        }
        if (e.type != AffordanceEvent.Type.COMPLETED || e.actor == null || e.target == null || e.binding != null || e.verb == null) return;
        World w = Universe.get().getWorld(e.target.world);
        SubjectRef block = block(e.target.type);
        if (w == null || block == null || e.verb.indexOf('|') >= 0) return;
        if (e.outcome == null) { // nothing there to roll: done, for knowitall.did, but it says nothing about the odds
            w.execute(() -> {
                WorldKnowledge wk = plugin.of(w, e.actor);
                if (wk == null) return;
                synchronized (plugin.core) {
                    wk.knowledge.deed(e.actor, block, "affordance:" + e.verb);
                }
            });
            return;
        }
        presses.computeIfAbsent(w.getName(), x -> new ArrayList<>())
            .add(new Press(e.actor, block, e.verb, new int[] {e.target.x, e.target.y, e.target.z}, w.getTick()));
    }

    /** A list CustomAffordances rolled for a player. On the world's thread. */
    void found(World w, Drops.Dropped d) {
        if (d.pos != null) finds.computeIfAbsent(w.getName(), x -> new ArrayList<>()).add(new Find(d, w.getTick()));
    }

    /** Counts the interactions whose finds have had time to arrive. On the world's thread, every tick. */
    void tick(World w, long now) {
        List<Press> l = presses.get(w.getName());
        List<Find> f = finds.get(w.getName());
        if (l != null && !l.isEmpty()) {
            for (Iterator<Press> it = l.iterator(); it.hasNext();) {
                Press p = it.next();
                if (now <= p.tick + FIND_WAIT) continue;
                it.remove();
                count(w, p, f == null ? new ArrayList<>() : f);
            }
        }
        if (f != null && !f.isEmpty()) f.removeIf(x -> now > x.tick + 3 * FIND_WAIT);
    }

    private void count(World w, Press p, List<Find> f) {
        Drops.Dropped got = null;
        for (Iterator<Find> it = f.iterator(); it.hasNext() && got == null;) {
            Find x = it.next();
            if (!p.actor.equals(x.drop.actor) || Math.abs(x.tick - p.tick) > FIND_WAIT || !java.util.Arrays.equals(p.pos, x.drop.pos)) continue;
            got = x.drop;
            it.remove();
        }
        WorldKnowledge wk = plugin.of(w, p.actor);
        if (wk == null) return;
        synchronized (plugin.core) {
            if (wk.store.subject(p.block) == null) return;
            Map<String, Long> items = got == null ? new TreeMap<>() : got.items;
            // Every kind of result counts against one tally: which list rolled is a detail of the rule, not of the block.
            wk.knowledge.observeDrop(p.actor, p.block, "affordance:" + p.verb, null, false, items, got == null ? "" : got.fingerprint, null);
        }
    }
}
