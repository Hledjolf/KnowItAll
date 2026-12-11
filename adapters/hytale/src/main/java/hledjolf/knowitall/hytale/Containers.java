package hledjolf.knowitall.hytale;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.ISystem;
import com.hypixel.hytale.component.system.RefSystem;
import com.hypixel.hytale.component.system.tick.RunWhenPausedSystem;
import com.hypixel.hytale.component.system.tick.TickingSystem;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock;
import com.hypixel.hytale.server.core.modules.interaction.components.PlacedByInteractionComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.accessor.SectionReader;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import knowitall.id.SubjectRef;
import org.joml.Vector3i;

/**
 * Containers opened (MODEL.md §3.4; probe\RESULTS.md §2). A generated chest is rolled once, when its block entity is
 * added, so opening it observes that roll: <b>one trial per chest, by position, across all players</b>
 * ({@code Knowledge.observeOpened}); every opener still learns what's inside.
 * <p>No event fires when a container opens, so loaded containers are tracked as they're added and removed, and
 * every {@link #EVERY} ticks each one's open windows are compared with the last poll: a window for a new player is an
 * opening, and its contents at that moment are what they saw.
 * <p><b>Whose roll it was</b> (decision 12). The game forgets the block spawner and the drop list once it has filled a
 * chest, so both are noted as it happens: the spawner's id when its block appears, the list just before the stash
 * system rolls it. They're kept in the store until somebody opens the chest.
 * <p><b>Only containers the game filled count as trials:</b> one whose filling was seen, or one from before KnowItAll
 * was there: filled when added, and not placed by a player. A chest a player placed holds what players put in it, so
 * its openings teach the items but aren't trials of any drop list.
 */
final class Containers {
    static final long EVERY = 10;

    private final KnowItAllPlugin plugin;

    static final class Tracked {
        final boolean filledAtAdd;
        Set<UUID> open = new HashSet<>();

        Tracked(boolean filledAtAdd) {
            this.filledAtAdd = filledAtAdd;
        }
    }

    /** Per world name: loaded containers. Only touched on that world's thread. */
    private final Map<String, Map<Ref<ChunkStore>, Tracked>> loaded = new HashMap<>();
    private final Map<String, Long> lastPoll = new HashMap<>();

    Containers(KnowItAllPlugin plugin) {
        this.plugin = plugin;
    }

    private static World world(Store<ChunkStore> s) {
        try {
            return s.getExternalData().getWorld();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Positions where a block spawner stood, until its chest appears: world and position to the spawner's id. */
    private final Map<String, String> spawners = new java.util.concurrent.ConcurrentHashMap<>();
    /** Fillings seen before the world's store was open (the spawn area loads before boot ends): {world, position, tier, list}. */
    private final List<String[]> early = Collections.synchronizedList(new ArrayList<>());

    private static Vector3i at(Ref<ChunkStore> ref, Store<ChunkStore> s) {
        BlockModule.BlockStateInfo info = s.getComponent(ref, BlockModule.BlockStateInfo.getComponentType());
        Vector3i pos = new Vector3i();
        return info == null || !info.fillWorldPos(s, pos) ? null : pos;
    }

    private static String key(Vector3i p) {
        return p.x + "," + p.y + "," + p.z;
    }

    /**
     * What a chest's key starts with in the store: nothing in a world with notes of its own; in an instance its UUID, which
     * each copy has new, so that the temple's chests are new when the temple is.
     */
    static String prefix(World w) {
        return KnowItAllPlugin.instance(w) ? w.getWorldConfig().getUuid() + " " : "";
    }

    /** The world has stopped. */
    void gone(World w) {
        spawners.keySet().removeIf(k -> k.startsWith(w.getName() + " "));
    }

    private void filled(World w, String pos, String tier, String list) {
        synchronized (plugin.core) {
            WorldKnowledge wk = plugin.of(w);
            if (wk == null) {
                if (plugin.catalogue() == null) early.add(new String[] {w.getName(), pos, tier, list}); // still booting
                return;
            }
            wk.store.saveRolled(prefix(w) + pos, tier, list);
        }
    }

    /** The world's store is open: keep what was filled before. Call holding the core lock. */
    void opened(WorldKnowledge wk) {
        synchronized (early) {
            for (java.util.Iterator<String[]> it = early.iterator(); it.hasNext();) {
                String[] e = it.next();
                if (!e[0].equals(wk.world.getName())) continue;
                wk.store.saveRolled(e[1], e[2], e[3]);
                it.remove();
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Set<Dependency<ChunkStore>> before(String system) {
        Set<Dependency<ChunkStore>> out = new HashSet<>();
        try {
            Class<? extends ISystem<ChunkStore>> c = (Class<? extends ISystem<ChunkStore>>) Class.forName(system);
            out.add(new SystemDependency<ChunkStore, ISystem<ChunkStore>>(Order.BEFORE, (Class<ISystem<ChunkStore>>) c));
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
        return out;
    }

    /** Notes the spawner's id and, just before the roll, the list. A game without these systems loses only the tiers. */
    private void watchFilling() {
        var reg = plugin.getChunkStoreRegistry();
        Set<Dependency<ChunkStore>> stash = before("com.hypixel.hytale.builtin.adventure.stash.StashPlugin$StashSystem");
        Set<Dependency<ChunkStore>> spawner = before("com.hypixel.hytale.builtin.blockspawner.BlockSpawnerPlugin$BlockSpawnerSystem");
        if (stash == null || spawner == null) {
            plugin.warn("this game fills chests another way: they'll be counted without their tier and list");
            return;
        }
        reg.registerSystem(new RefSystem<ChunkStore>() {
            @Override
            public Query<ChunkStore> getQuery() {
                return com.hypixel.hytale.builtin.blockspawner.state.BlockSpawner.getComponentType();
            }

            @Override
            public Set<Dependency<ChunkStore>> getDependencies() {
                return spawner;
            }

            @Override
            public void onEntityAdded(Ref<ChunkStore> ref, AddReason reason, Store<ChunkStore> s, CommandBuffer<ChunkStore> b) {
                World w = world(s);
                if (w == null || !w.getWorldConfig().isBlockSpawnersResolved()) return;
                var sp = s.getComponent(ref, com.hypixel.hytale.builtin.blockspawner.state.BlockSpawner.getComponentType());
                Vector3i pos = at(ref, s);
                if (sp != null && sp.getBlockSpawnerId() != null && pos != null) spawners.put(w.getName() + " " + key(pos), sp.getBlockSpawnerId());
            }

            @Override
            public void onEntityRemove(Ref<ChunkStore> ref, RemoveReason reason, Store<ChunkStore> s, CommandBuffer<ChunkStore> b) {
            }
        });
        reg.registerSystem(new RefSystem<ChunkStore>() {
            @Override
            public Query<ChunkStore> getQuery() {
                return ItemContainerBlock.getComponentType();
            }

            @Override
            public Set<Dependency<ChunkStore>> getDependencies() {
                return stash;
            }

            @Override
            public void onEntityAdded(Ref<ChunkStore> ref, AddReason reason, Store<ChunkStore> s, CommandBuffer<ChunkStore> b) {
                World w = world(s);
                if (w == null) return;
                Vector3i pos = at(ref, s);
                if (pos == null) return;
                String tier = spawners.remove(w.getName() + " " + key(pos));
                ItemContainerBlock icb = s.getComponent(ref, ItemContainerBlock.getComponentType());
                String list = icb == null ? null : icb.getDroplist();
                if (list == null || list.trim().isEmpty() || !w.getWorldConfig().isBlockSpawnersResolved()) return;
                filled(w, key(pos), tier, list);
            }

            @Override
            public void onEntityRemove(Ref<ChunkStore> ref, RemoveReason reason, Store<ChunkStore> s, CommandBuffer<ChunkStore> b) {
            }
        });
    }

    void register() {
        watchFilling();
        var reg = plugin.getChunkStoreRegistry();
        reg.registerSystem(new RefSystem<ChunkStore>() {
            @Override
            public Query<ChunkStore> getQuery() {
                return ItemContainerBlock.getComponentType();
            }

            @Override
            public void onEntityAdded(Ref<ChunkStore> ref, AddReason reason, Store<ChunkStore> s, CommandBuffer<ChunkStore> b) {
                World w = world(s);
                if (w == null) return;
                ItemContainerBlock icb = s.getComponent(ref, ItemContainerBlock.getComponentType());
                ItemContainer inv = icb == null ? null : icb.getItemContainer();
                boolean filled = inv != null && !inv.isEmpty()
                    && s.getComponent(ref, PlacedByInteractionComponent.getComponentType()) == null;
                loaded.computeIfAbsent(w.getName(), x -> new HashMap<>()).put(ref, new Tracked(filled));
            }

            @Override
            public void onEntityRemove(Ref<ChunkStore> ref, RemoveReason reason, Store<ChunkStore> s, CommandBuffer<ChunkStore> b) {
                World w = world(s);
                Map<Ref<ChunkStore>, Tracked> m = w == null ? null : loaded.get(w.getName());
                if (m != null) m.remove(ref);
            }
        });
        reg.registerSystem(new Polling());
    }

    /**
     * Runs while the world's blocks are paused too: the Forgotten Temple's always are ({@code IsTicking: false} in its
     * {@code instance.bson}), and the game then ticks only the chunk systems that say so.
     */
    private final class Polling extends TickingSystem<ChunkStore> implements RunWhenPausedSystem<ChunkStore> {
        @Override
        public void tick(float dt, int index, Store<ChunkStore> s) {
            World w = world(s);
            if (w == null) return;
            Long last = lastPoll.get(w.getName());
            long now = w.getTick();
            if (last != null && now - last < EVERY && now >= last) return;
            lastPoll.put(w.getName(), now);
            Map<Ref<ChunkStore>, Tracked> m = loaded.get(w.getName());
            if (m == null || m.isEmpty()) return;
            try {
                poll(w, s, m);
            } catch (RuntimeException e) {
                plugin.warn("containers in " + w.getName() + " failed: " + e);
            }
        }
    }

    private void poll(World w, Store<ChunkStore> s, Map<Ref<ChunkStore>, Tracked> m) {
        for (Map.Entry<Ref<ChunkStore>, Tracked> e : m.entrySet()) {
            Ref<ChunkStore> ref = e.getKey();
            Tracked t = e.getValue();
            if (!ref.isValid()) continue;
            ItemContainerBlock icb = s.getComponent(ref, ItemContainerBlock.getComponentType());
            if (icb == null) continue;
            Map<UUID, ?> windows = icb.getWindows();
            if (windows == null || windows.isEmpty()) {
                t.open.clear();
                continue;
            }
            Set<UUID> now = new HashSet<>(windows.keySet());
            for (UUID player : now) {
                if (!t.open.contains(player)) opened(w, s, ref, icb, t, player);
            }
            t.open = now;
        }
    }

    private void opened(World w, Store<ChunkStore> s, Ref<ChunkStore> ref, ItemContainerBlock icb, Tracked t, UUID player) {
        WorldKnowledge wk = plugin.of(w, player.toString());
        if (wk == null) return;
        Vector3i pos = at(ref, s);
        if (pos == null) return;
        String key = prefix(w) + key(pos);
        BlockType type;
        try {
            type = BlockType.getAssetMap().getAsset(new SectionReader(w.getChunkStore()).getBlock(pos.x, pos.y, pos.z));
        } catch (RuntimeException ex) {
            return;
        }
        if (type == null || type.getId() == null) return;
        Map<String, Long> contents = new TreeMap<>();
        ItemContainer inv = icb.getItemContainer();
        if (inv != null) {
            inv.forEach((slot, st) -> add(contents, st));
        }
        // An open chest is in its open state: the chest is the block that's a state of.
        SubjectRef block = Observers.block(type);
        if (block == null) return;
        SubjectRef where = place(w, player);
        synchronized (plugin.core) {
            if (wk.store.subject(block) == null) return;
            if (t.filledAtAdd || wk.store.rolled(key) != null) wk.knowledge.observeOpened(player.toString(), key, block, where, contents);
            else wk.knowledge.seenInside(player.toString(), block, contents);
        }
    }

    /** The region the player is in, as a place, or null. */
    static SubjectRef place(World w, UUID player) {
        try {
            for (PlayerRef pr : w.getPlayerRefs()) {
                if (!player.equals(pr.getUuid()) || pr.getReference() == null || !pr.getReference().isValid()) continue;
                Player p = pr.getReference().getStore().getComponent(pr.getReference(), Player.getComponentType());
                var zone = p == null ? null : p.getWorldMapTracker().getCurrentZone();
                return zone == null || zone.regionName() == null ? null : SubjectRef.parse("place:" + zone.regionName());
            }
        } catch (RuntimeException e) {
            return null;
        }
        return null;
    }

    private static void add(Map<String, Long> m, ItemStack st) {
        if (st == null || st.getItemId() == null || st.getQuantity() <= 0) return;
        Long had = m.get(st.getItemId());
        m.put(st.getItemId(), (had == null ? 0 : had) + st.getQuantity());
    }
}
