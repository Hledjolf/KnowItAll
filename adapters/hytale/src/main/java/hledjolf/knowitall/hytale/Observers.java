package hledjolf.knowitall.hytale;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.component.system.RefSystem;
import com.hypixel.hytale.component.system.tick.TickingSystem;
import com.hypixel.hytale.protocol.GameMode;
import com.hypixel.hytale.server.core.asset.type.attitude.Attitude;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockGathering;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.event.events.ecs.BreakBlockEvent;
import com.hypixel.hytale.server.core.event.events.ecs.InteractivelyPickupItemEvent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathSystems;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.DefaultEntityStatTypes;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.accessor.SectionReader;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.TargetUtil;
import com.hypixel.hytale.server.npc.entities.NPCEntity;
import com.hypixel.hytale.server.npc.role.support.WorldSupport;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import knowitall.catalogue.Catalogue;
import knowitall.catalogue.Route;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.odds.RuledOdds;
import org.joml.Vector3d;
import org.joml.Vector3i;

/**
 * What players do, as trials (MODEL.md §1, "Observations"; CONTRACT.md §3.4a). What dropped comes from CommandDeck's
 * {@code core.loot_dropped} ({@link Drops}); this keeps what that event can't say:
 * <ul>
 * <li><b>How a block was broken.</b> {@code BreakBlockEvent} on a player notes the action (harvest, soft, break, or
 * break with a tool the block has a route for), matched to the drop's event by player and position.</li>
 * <li><b>Drops of nothing.</b> A roll that gives nothing puts nothing in the world, so no event comes. A break or kill
 * whose event hasn't come after {@link #EMPTY_WAIT} ticks is a trial that gave nothing, if its roll can give nothing.
 * Without these, anything rarer than always would read as too common.</li>
 * <li><b>Farming harvests,</b> which CommandDeck leaves as they are: the crop goes straight to the player's hand with
 * only {@code InteractivelyPickupItemEvent}, before the plant changes, so the plant is the block they're looking at.
 * No loot rule reaches these, so they're counted with no fingerprint.</li>
 * <li><b>Damage</b> (MODEL.md §4), in the damage module's inspect group, after filters: a hit a player takes from an
 * NPC widens that creature's believed {@code damage} range and teaches {@code hostile}; damage dealt to an NPC is
 * summed, and at its death the sum, at most its full health, is one {@code health} observation for the killer.</li>
 * </ul>
 * Containers are {@link Containers}; native imports (memories, regions, recipes, reputation) are {@link Natives}.
 */
final class Observers {
    private final KnowItAllPlugin plugin;
    final Drops drops;
    /** CustomAffordances' verbs, or null without it. */
    volatile Affordances affordances;
    /** Per world name: breaks, kills and farming harvests waiting for their drops. Each list is only touched on its world's thread. */
    private final Map<String, List<Break>> breaks = new ConcurrentHashMap<>();
    private final Map<String, List<Kill>> kills = new ConcurrentHashMap<>();
    private final Map<String, List<Break>> farmed = new ConcurrentHashMap<>();
    /** Breaks and kills in a row that should have raised an event and didn't. Past a few, "no event" says nothing. */
    private final AtomicInteger missed = new AtomicInteger();
    private static final StackWalker WALKER = StackWalker.getInstance();
    /** Damage dealt to each NPC so far, for its health at death. Only touched on its world's thread. */
    private final Map<Ref<EntityStore>, double[]> dealt = new ConcurrentHashMap<>();
    private final Map<String, Long> lastSweep = new ConcurrentHashMap<>();
    private final Map<String, Long> lastCheck = new ConcurrentHashMap<>();

    /** A block a player broke or harvested: what its drop's event doesn't say. */
    static final class Break {
        final String player;
        final SubjectRef block;
        /** The block's state, as CommandDeck names it; and whether it's other than the block's own. */
        final String state;
        final boolean stateful;
        final String action;
        /** The list the block's own route rolls, or null. */
        final String list;
        /** The block's own item when the game gives that instead of the list for a block a player placed, else null. */
        final String placedItem;
        final int[] pos;
        final long tick;
        final BreakBlockEvent event;
        /** Filled for farming harvests only. */
        final Map<String, Long> items = new TreeMap<>();

        Break(String player, SubjectRef block, BlockType type, String action, String list, Vector3i pos, long tick, BreakBlockEvent event) {
            this.player = player;
            this.block = block;
            String st = type.getCurrentInteractionState();
            this.stateful = !block.id().equals(type.getId());
            this.state = Drops.GAME + (st == null ? "default" : st);
            this.action = action;
            this.list = list == null || list.trim().isEmpty() ? null : list;
            BlockGathering g = type.getGathering();
            this.placedItem = g != null && g.shouldUseDefaultDropWhenPlaced() && type.getItem() != null ? type.getItem().getId() : null;
            this.pos = new int[] {pos.x(), pos.y(), pos.z()};
            this.tick = tick;
            this.event = event;
        }
    }

    static final class Kill {
        final String player;
        final String role;
        final String dropList;
        final Ref<EntityStore> npc;
        Vector3d pos;
        final long started;
        long removed = -1;
        Kill(String player, String role, String dropList, Ref<EntityStore> npc, Vector3d pos, long started) {
            this.player = player;
            this.role = role;
            this.dropList = dropList;
            this.npc = npc;
            this.pos = pos;
            this.started = started;
        }
    }

    /** Ticks a drop's event may take (the bus delays a burst) before its absence means nothing dropped. */
    static final long EMPTY_WAIT = 40;
    static final long KILL_TIMEOUT = 20 * 30;
    /** How far a player can reach a crop. */
    static final double REACH = 8;

    Observers(KnowItAllPlugin plugin) {
        this.plugin = plugin;
        this.drops = new Drops(plugin, this);
    }

    /** Test runs only: an NPC counted as a player, since a headless server has none. Null otherwise. */
    static volatile Ref<EntityStore> standIn;
    static final String STAND_IN = "00000000-0000-4000-8000-00000000c0de";

    private static World world(Store<EntityStore> s) {
        try {
            return s.getExternalData().getWorld();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String playerId(Store<EntityStore> s, Ref<EntityStore> ref) {
        if (ref == null || !ref.isValid()) return null;
        PlayerRef p = s.getComponent(ref, PlayerRef.getComponentType());
        if (p == null) return ref.equals(standIn) ? STAND_IN : null;
        return String.valueOf(p.getUuid());
    }

    private static void add(Map<String, Long> m, ItemStack st) {
        if (st == null || st.getItemId() == null || st.getQuantity() <= 0) return;
        Long had = m.get(st.getItemId());
        m.put(st.getItemId(), (had == null ? 0 : had) + st.getQuantity());
    }

    void register() {
        var reg = plugin.getEntityStoreRegistry();
        reg.registerSystem(new EntityEventSystem<EntityStore, Damage>(Damage.class) {
            @Override
            public Query<EntityStore> getQuery() {
                return Query.or(PlayerRef.getComponentType(), NPCEntity.getComponentType());
            }

            @Override
            public com.hypixel.hytale.component.SystemGroup<EntityStore> getGroup() {
                try {
                    return com.hypixel.hytale.server.core.modules.entity.damage.DamageModule.get().getInspectDamageGroup();
                } catch (RuntimeException e) {
                    return null;
                }
            }

            @Override
            public void handle(int i, ArchetypeChunk<EntityStore> c, Store<EntityStore> s, CommandBuffer<EntityStore> b, Damage d) {
                if (d.isCancelled() || d.getAmount() <= 0 || !(d.getSource() instanceof Damage.EntitySource)) return;
                World w = world(s);
                if (w == null) return;
                Ref<EntityStore> target = c.getReferenceTo(i);
                Ref<EntityStore> from = ((Damage.EntitySource) d.getSource()).getRef();
                if (from == null || !from.isValid()) return;
                String hurtPlayer = playerId(s, target);
                if (hurtPlayer != null) {
                    NPCEntity npc = s.getComponent(from, NPCEntity.getComponentType());
                    if (npc != null) damageTaken(w, hurtPlayer, npc.getRoleName(), d.getAmount());
                    return;
                }
                if (s.getComponent(target, NPCEntity.getComponentType()) != null) {
                    dealt.computeIfAbsent(target, x -> new double[1])[0] += d.getAmount();
                }
            }
        });
        reg.registerSystem(new EntityEventSystem<EntityStore, BreakBlockEvent>(BreakBlockEvent.class) {
            @Override
            public Query<EntityStore> getQuery() {
                return PlayerRef.getComponentType();
            }

            @Override
            public void handle(int i, ArchetypeChunk<EntityStore> c, Store<EntityStore> s, CommandBuffer<EntityStore> b, BreakBlockEvent e) {
                World w = world(s);
                Ref<EntityStore> ref = c.getReferenceTo(i);
                String player = playerId(s, ref);
                BlockType type = e.getBlockType();
                if (w == null || player == null || type == null || !drops.listening()) return;
                // In creative mode nothing drops, whatever the odds.
                Player p = s.getComponent(ref, Player.getComponentType());
                if (p == null || p.getGameMode() == GameMode.Creative) return;
                SubjectRef block = block(type);
                if (block == null) return;
                BlockGathering g = type.getGathering();
                String action;
                String list = null;
                if (WALKER.walk(f -> f.anyMatch(x -> x.getMethodName().equals("performPickupByInteraction")))) {
                    action = "harvest";
                    if (g != null && g.getHarvest() != null) list = g.getHarvest().getDropListId();
                } else {
                    String tool = toolRoute(g, e.getItemInHand());
                    if (tool != null) {
                        action = "break:" + tool;
                    } else if (g != null && g.isSoft()) {
                        action = "soft";
                        if (g.getSoft() != null) list = g.getSoft().getDropListId();
                    } else {
                        action = "break";
                        if (g != null && g.getBreaking() != null) list = g.getBreaking().getDropListId();
                    }
                }
                note(w, new Break(player, block, type, action, list, e.getTargetBlock(), w.getTick(), e));
            }
        });
        reg.registerSystem(new EntityEventSystem<EntityStore, InteractivelyPickupItemEvent>(InteractivelyPickupItemEvent.class) {
            @Override
            public Query<EntityStore> getQuery() {
                return PlayerRef.getComponentType();
            }

            @Override
            public void handle(int i, ArchetypeChunk<EntityStore> c, Store<EntityStore> s, CommandBuffer<EntityStore> b, InteractivelyPickupItemEvent e) {
                World w = world(s);
                if (w == null || e.isCancelled()) return;
                if (!WALKER.walk(f -> f.anyMatch(x -> x.getClassName().endsWith(".FarmingUtil")))) return;
                try {
                    farmed(w, s, c.getReferenceTo(i), e.getItemStack());
                } catch (RuntimeException ex) {
                    drops.warnOnce("a farming harvest couldn't be read: " + ex);
                }
            }
        });
        // A death is a component added to a living mob, not an entity added: a RefSystem never hears of it.
        reg.registerSystem(new DeathSystems.OnDeathSystem() {
            @Override
            public Query<EntityStore> getQuery() {
                return NPCEntity.getComponentType();
            }

            @Override
            public void onComponentAdded(Ref<EntityStore> ref, DeathComponent d, Store<EntityStore> s, CommandBuffer<EntityStore> b) {
                World w = world(s);
                if (w == null) return;
                NPCEntity npc = s.getComponent(ref, NPCEntity.getComponentType());
                if (d == null || npc == null) return;
                Damage info = d.getDeathInfo();
                String player = null;
                if (info != null && info.getSource() instanceof Damage.EntitySource) player = playerId(s, ((Damage.EntitySource) info.getSource()).getRef());
                if (player == null) return; // only players' kills are trials
                TransformComponent tc = s.getComponent(ref, TransformComponent.getComponentType());
                String list = null;
                try {
                    list = npc.getRole() == null ? null : npc.getRole().getDropListId();
                    if (list != null && list.trim().isEmpty()) list = null;
                } catch (RuntimeException ignored) {
                }
                drops.tags(npc.getRoleName(), tags(s, ref));
                kills.computeIfAbsent(w.getName(), k -> new ArrayList<>())
                    .add(new Kill(player, npc.getRoleName(), list, ref, tc == null ? null : new Vector3d(tc.getPosition()), w.getTick()));
                double[] sum = dealt.remove(ref);
                if (sum != null && sum[0] > 0) healthSeen(w, player, npc.getRoleName(), Math.min(sum[0], fullHealth(s, ref)));
            }
        });
        reg.registerSystem(new RefSystem<EntityStore>() {
            @Override
            public Query<EntityStore> getQuery() {
                return Query.and(DeathComponent.getComponentType(), NPCEntity.getComponentType());
            }

            @Override
            public void onEntityAdded(Ref<EntityStore> ref, AddReason reason, Store<EntityStore> s, CommandBuffer<EntityStore> b) {
            }

            @Override
            public void onEntityRemove(Ref<EntityStore> ref, RemoveReason reason, Store<EntityStore> s, CommandBuffer<EntityStore> b) {
                World w = world(s);
                List<Kill> l = w == null ? null : kills.get(w.getName());
                if (l == null) return;
                TransformComponent tc = s.getComponent(ref, TransformComponent.getComponentType());
                for (Kill k : l) {
                    if (k.npc.equals(ref)) {
                        k.removed = w.getTick();
                        if (tc != null) k.pos = new Vector3d(tc.getPosition()); // the corpse may have slid since death
                    }
                }
            }
        });
        reg.registerSystem(new TickingSystem<EntityStore>() {
            @Override
            public void tick(float dt, int index, Store<EntityStore> s) {
                World w = world(s);
                if (w == null) return;
                long now = w.getTick();
                if (due(lastCheck, w, now, 20)) drops.check();
                if (due(lastSweep, w, now, 1200)) dealt.keySet().removeIf(r -> !r.isValid());
                if (affordances != null) affordances.tick(w, now);
                List<Break> f = farmed.get(w.getName());
                if (f != null && !f.isEmpty()) {
                    for (Break h : take(f, h -> now > h.tick)) count(w, h, h.list, false, h.items, "", null);
                }
                List<Break> b = breaks.get(w.getName());
                if (b != null && !b.isEmpty()) {
                    for (Break br : take(b, br -> now > br.tick + EMPTY_WAIT)) emptyBreak(w, br);
                }
                List<Kill> l = kills.get(w.getName());
                if (l != null && !l.isEmpty()) {
                    for (Kill k : take(l, k -> (k.removed >= 0 && now > k.removed + EMPTY_WAIT) || now > k.started + KILL_TIMEOUT)) emptyKill(w, k);
                }
            }
        });
    }

    /** The most health the creature can have: a last blow counts only for what was left to take. */
    private static double fullHealth(Store<EntityStore> s, Ref<EntityStore> ref) {
        try {
            EntityStatMap m = s.getComponent(ref, EntityStatMap.getComponentType());
            EntityStatValue v = m == null ? null : m.get(DefaultEntityStatTypes.getHealth());
            if (v != null && v.getMax() > 0) return v.getMax();
        } catch (RuntimeException ignored) {
            // no stats: the damage dealt stands
        }
        return Double.MAX_VALUE;
    }

    /** A break waiting for its drop. On the world's thread. */
    void note(World w, Break br) {
        breaks.computeIfAbsent(w.getName(), x -> new ArrayList<>()).add(br);
    }

    private static boolean due(Map<String, Long> last, World w, long now, long every) {
        Long t = last.get(w.getName());
        if (t != null && now >= t && now - t < every) return false;
        last.put(w.getName(), now);
        return true;
    }

    /** Takes out what's due. The list is whole again before anything is counted. */
    private static <T> List<T> take(List<T> from, Predicate<T> due) {
        List<T> out = new ArrayList<>();
        for (Iterator<T> it = from.iterator(); it.hasNext();) {
            T x = it.next();
            if (!due.test(x)) continue;
            it.remove();
            out.add(x);
        }
        return out;
    }

    /** The block a block type is, or is a state of. */
    static SubjectRef block(BlockType type) {
        String base = type.getDefaultStateKey();
        try {
            return new SubjectRef(Kind.BLOCK, base == null ? type.getId() : base);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * The tool route a held item takes on a block, or null. The game matches a route's tool type with the tool named in
     * the item's interaction, which the event doesn't carry; the items are named for it ({@code Tool_Shears_Basic}).
     */
    private static String toolRoute(BlockGathering g, ItemStack held) {
        if (g == null || g.getToolData() == null || held == null || held.getItemId() == null) return null;
        String id = held.getItemId().toLowerCase(Locale.ROOT);
        for (String t : new TreeMap<>(g.getToolData()).keySet()) {
            if (t != null && !t.isEmpty() && t.indexOf('|') < 0 && id.contains(t.toLowerCase(Locale.ROOT))) return t;
        }
        return null;
    }

    /** The entity tags CommandDeck gives a mob from its attitude to players, which loot rules can ask for. */
    private static Set<String> tags(Store<EntityStore> s, Ref<EntityStore> ref) {
        Set<String> out = new TreeSet<>();
        WorldSupport ws = s.getComponent(ref, WorldSupport.getComponentType());
        Attitude a = ws == null ? null : ws.getDefaultPlayerAttitude();
        if (a == Attitude.HOSTILE) out.add("core:hostile");
        else if (a == Attitude.NEUTRAL || a == Attitude.FRIENDLY || a == Attitude.REVERED) out.add("core:passive");
        if (a != null) out.add("hytale:Attitude=" + a.name());
        return out;
    }

    /** A crop's stack handed to a player by the farming harvest: gathered with the tick's others from the same plant. */
    private void farmed(World w, Store<EntityStore> s, Ref<EntityStore> ref, ItemStack stack) {
        String player = playerId(s, ref);
        if (player == null) return;
        Vector3i at = TargetUtil.getTargetBlockOrigin(ref, REACH, s);
        if (at == null) return;
        long tick = w.getTick();
        List<Break> l = farmed.computeIfAbsent(w.getName(), x -> new ArrayList<>());
        Break h = null;
        for (Break x : l) {
            if (x.tick == tick && x.player.equals(player) && x.pos[0] == at.x() && x.pos[1] == at.y() && x.pos[2] == at.z()) h = x;
        }
        if (h == null) {
            BlockType type = BlockType.getAssetMap().getAsset(new SectionReader(w.getChunkStore()).getBlock(at.x(), at.y(), at.z()));
            BlockGathering g = type == null ? null : type.getGathering();
            SubjectRef block = g == null || g.getHarvest() == null ? null : block(type);
            if (block == null) return; // not looking at the plant any more
            h = new Break(player, block, type, "harvest", g.getHarvest().getDropListId(), at, tick, null);
            l.add(h);
        }
        add(h.items, stack);
    }

    // ---- CommandDeck's drops ------------------------------------------------------------------------------------

    /** A block's final drop, on its world's thread. */
    void blockDropped(World w, Drops.Dropped d) {
        missed.set(0);
        if (d.pos == null) return;
        Break br = null;
        List<Break> l = breaks.get(w.getName());
        if (l != null) {
            for (Break x : l) {
                if (x.player.equals(d.actor) && x.pos[0] == d.pos[0] && x.pos[1] == d.pos[1] && x.pos[2] == d.pos[2] && x.block.id().equals(d.id)) br = x;
            }
        }
        if (br != null) {
            l.remove(br);
            RuledOdds o = br.action.startsWith("break:") ? null
                : drops.behind(w, br.player, br.block, br.action, br.list, br.state, br.pos, d.fingerprint);
            count(w, br, d.list, d.swapped, d.items, d.fingerprint, o);
            return;
        }
        // No break: a tool that changed the block's state and shook something off (a scraper). Its route is the tool's.
        Catalogue cat = plugin.catalogue();
        WorldKnowledge wk = plugin.of(w, d.actor);
        SubjectRef block = SubjectRef.parse("block:" + d.id);
        if (cat == null || wk == null || block == null) return;
        String action = null;
        for (Route r : cat.routes(block)) {
            if (!r.action.startsWith("break:")) continue;
            if (action != null) return; // several tools: which one isn't known
            action = r.action;
        }
        synchronized (plugin.core) {
            if (action != null && wk.store.subject(block) != null) wk.knowledge.observeDrop(d.actor, block, action, null, false, d.items, d.fingerprint, null);
        }
    }

    /** A mob's final drop, without what it carried, on its world's thread. */
    void mobDropped(World w, Drops.Dropped d) {
        missed.set(0);
        Kill k = null;
        double best = Double.MAX_VALUE;
        List<Kill> l = kills.get(w.getName());
        if (l != null) {
            for (Kill x : l) {
                if (!x.player.equals(d.actor) || !d.id.equals(x.role)) continue;
                double far = d.pos == null || x.pos == null ? 1e6 : x.pos.distanceSquared(d.pos[0] + 0.5, d.pos[1] + 0.5, d.pos[2] + 0.5);
                if (k == null || far < best) {
                    k = x;
                    best = far;
                }
            }
        }
        if (k == null) return; // its kill was given up on, or began before we were listening
        l.remove(k);
        SubjectRef c = creature(k.role);
        if (c == null) return;
        RuledOdds o = drops.behind(w, k.player, c, "kill", k.dropList, null, d.pos, d.fingerprint);
        countKill(w, k, c, d.list, d.swapped, d.items, d.fingerprint, o);
    }

    private void countKill(World w, Kill k, SubjectRef c, String list, boolean swapped, Map<String, Long> items, String fingerprint, RuledOdds o) {
        WorldKnowledge wk = plugin.of(w, k.player);
        Catalogue cat = plugin.catalogue();
        if (wk == null) return;
        synchronized (plugin.core) {
            if (cat != null && k.dropList != null) cat.addRoute(new Route(c, "kill", k.dropList, null, 1, null));
            if (wk.store.subject(c) != null) wk.knowledge.observeDrop(k.player, c, "kill", list, swapped, items, fingerprint, o);
        }
    }

    private void count(World w, Break br, String list, boolean swapped, Map<String, Long> items, String fingerprint, RuledOdds o) {
        WorldKnowledge wk = plugin.of(w, br.player);
        Catalogue cat = plugin.catalogue();
        if (wk == null || cat == null || (br.event != null && br.event.isCancelled())) return;
        synchronized (plugin.core) {
            if (wk.store.subject(br.block) == null) return;
            Route r = cat.route(br.block, br.action);
            // Not a trial of the block's odds: a block a player placed that gives itself back instead of its list, or a
            // state of the block that gives an item of its own.
            boolean placed = br.placedItem != null && items.size() == 1 && items.containsKey(br.placedItem) && (r == null || !br.placedItem.equals(r.item));
            boolean ownItem = br.stateful && list == null && (r == null || r.listId != null || !items.containsKey(r.item));
            if (placed || ownItem) wk.knowledge.learnYield(br.player, br.block, br.action, items);
            else wk.knowledge.observeDrop(br.player, br.block, br.action, list, swapped, items, fingerprint, o);
        }
    }

    /** Whether a missing event can be taken to mean an empty drop. */
    private boolean hearing() {
        return drops.listening() && missed.get() < 3;
    }

    private void emptyBreak(World w, Break br) {
        if ((br.event != null && br.event.isCancelled()) || !hearing() || br.action.startsWith("break:")) return;
        if (br.list == null) {
            missed.incrementAndGet(); // its own item always drops
            return;
        }
        RuledOdds o = drops.at(w, br.player, br.block, br.action, br.list, br.state, br.pos);
        String rolled = o == null || o.list == null ? br.list : o.list;
        if (!canGiveNothing(w, br.block, br.action, rolled)) {
            missed.incrementAndGet();
            return;
        }
        count(w, br, rolled, !rolled.equals(br.list), new TreeMap<>(), o == null ? "" : o.fingerprint, o);
    }

    private void emptyKill(World w, Kill k) {
        SubjectRef c = creature(k.role);
        if (c == null || k.removed < 0) return; // never removed: it hasn't dropped
        if (k.dropList == null) {
            countKill(w, k, c, null, false, new TreeMap<>(), "", null); // nothing to roll: a kill all the same
            return;
        }
        if (!hearing()) return;
        int[] pos = k.pos == null ? null : new int[] {(int) Math.floor(k.pos.x), (int) Math.floor(k.pos.y), (int) Math.floor(k.pos.z)};
        RuledOdds o = drops.at(w, k.player, c, "kill", k.dropList, null, pos);
        String rolled = o == null || o.list == null ? k.dropList : o.list;
        if (!canGiveNothing(w, c, "kill", rolled)) {
            missed.incrementAndGet();
            return;
        }
        countKill(w, k, c, rolled, !rolled.equals(k.dropList), new TreeMap<>(), o == null ? "" : o.fingerprint, o);
    }

    private boolean canGiveNothing(World w, SubjectRef subject, String action, String list) {
        WorldKnowledge wk = plugin.of(w);
        if (wk == null) return false;
        synchronized (plugin.core) {
            return wk.knowledge.canGiveNothing(subject, action, list);
        }
    }

    private static SubjectRef creature(String role) {
        if (role == null) return null;
        try {
            return new SubjectRef(Kind.CREATURE, role);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private void damageTaken(World w, String player, String role, float amount) {
        WorldKnowledge wk = plugin.of(w, player);
        SubjectRef c = creature(role);
        if (wk == null || c == null) return;
        synchronized (plugin.core) {
            if (wk.store.subject(c) == null) return;
            wk.knowledge.observeRange(player, c, "damage", amount);
            wk.knowledge.importFact(player, c, "hostile", true,
                new knowitall.model.Source(knowitall.model.SourceType.EXPERIENCE, null, "trusted", wk.knowledge.now()));
        }
    }

    private void healthSeen(World w, String player, String role, double total) {
        WorldKnowledge wk = plugin.of(w, player);
        SubjectRef c = creature(role);
        if (wk == null || c == null) return;
        synchronized (plugin.core) {
            if (wk.store.subject(c) != null) wk.knowledge.observeRange(player, c, "health", total);
        }
    }
}
