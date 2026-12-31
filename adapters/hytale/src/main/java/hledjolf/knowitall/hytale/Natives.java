package hledjolf.knowitall.hytale;

import com.hypixel.hytale.builtin.adventure.memories.MemoriesPlugin;
import com.hypixel.hytale.builtin.adventure.memories.component.PlayerMemories;
import com.hypixel.hytale.builtin.adventure.memories.memories.Memory;
import com.hypixel.hytale.builtin.adventure.memories.memories.npc.NPCMemory;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.component.system.tick.TickingSystem;
import com.hypixel.hytale.protocol.GameMode;
import com.hypixel.hytale.protocol.Opacity;
import com.hypixel.hytale.protocol.packets.interface_.NotificationStyle;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.item.config.CraftingRecipe;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.data.PlayerConfigData;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.MaterialQuantity;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.WorldMapTracker;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.NotificationUtil;
import com.hypixel.hytale.server.core.util.TargetUtil;
import com.hypixel.hytale.server.npc.NPCPlugin;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import com.hypixel.hytale.server.npc.role.Role;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import knowitall.engine.Imports;
import knowitall.engine.Knowledge;
import knowitall.notes.Toasts;

/**
 * The game's own per-player knowledge, copied in (MODEL.md §5), and what else each player's notes need every couple of
 * seconds: notices of what they've learned, and the way to a place. None of it fires an event, so each world's online
 * players are compared, every {@link #EVERY} ticks, with what was last seen of them:
 * <ul>
 * <li><b>Memories at gathering:</b> a memory newly in the player's {@code PlayerMemories} set was gathered by them
 * (nearness or a kill): {@code encountered}, first-hand.</li>
 * <li><b>Memories at recording:</b> the world record ({@code MemoriesPlugin.getRecordedMemories()}) has no recorder,
 * so every player gets {@code exists} for everything in it, including memories recorded before KnowItAll ran.</li>
 * <li><b>Discovered regions</b> ({@code PlayerConfigData.getDiscoveredZones()}, which holds region names):
 * {@code visited} and {@code named}.</li>
 * <li><b>Known recipes:</b> {@code learned} on the recipe's item.</li>
 * <li><b>Reputation:</b> {@code standing} on the {@code people} subject.</li>
 * </ul>
 * What an operator made a player forget isn't given back by the game's old record, only by what happens from then on
 * ({@link Imports}); a region is then learned again by walking into it, and a creature by walking up to one.
 * <b>Walking up</b> to any creature or character, in Adventure mode, meets it (CONTRACT.md §12.5): within the game's
 * own meeting distance and in sight, whether or not the game keeps a Memory of it. The game forgets such a region too, once the
 * player is out of it ({@code WorldMapTracker.undiscoverZones}), so that walking in is a discovery again, with the game's
 * own title. It's left while they stand in it, because the game would find it again at once.
 * Each import is safe to repeat, so the first poll after a restart, or after KnowItAll is installed, catches up.
 * Not imported: discovered instances (they're per-instance UUIDs, with no subject to put them on yet).
 */
final class Natives {
    static final long EVERY = 40;

    private final KnowItAllPlugin plugin;
    /**
     * Per world name, per player id: what the last poll saw. Each world ticks on its own thread, so the maps by world are
     * shared by every world's thread (two worlds starting at once met in a plain map's computeIfAbsent); the map of one
     * world's players is only touched on that world's thread.
     */
    private final Map<String, Map<String, Seen>> seen = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Long> lastPoll = new java.util.concurrent.ConcurrentHashMap<>();
    private boolean memoriesWarned;
    private boolean nearWarned;
    /** How close the game gathers a creature's memory, in blocks ({@code NPCMemoryProvider.DEFAULT_RADIUS}). */
    static final double NEAR = 10;

    static final class Seen {
        Set<String> gathered = new HashSet<>();
        int recorded = -1;
        /** The game's discovered regions at the last look; null before the first. */
        Set<String> zones;
        int recipes = -1;
        Map<String, Integer> reputation = new TreeMap<>();
        /** The region they're in. */
        String region;
        boolean first = true;
    }

    Natives(KnowItAllPlugin plugin) {
        this.plugin = plugin;
    }

    void register() {
        plugin.getEntityStoreRegistry().registerSystem(new TickingSystem<EntityStore>() {
            @Override
            public void tick(float dt, int index, Store<EntityStore> s) {
                World w;
                try {
                    w = s.getExternalData().getWorld();
                } catch (RuntimeException e) {
                    return;
                }
                if (w == null) return;
                Long last = lastPoll.get(w.getName());
                long now = w.getTick();
                if (last != null && now - last < EVERY && now >= last) return;
                lastPoll.put(w.getName(), now);
                try {
                    poll(w, s);
                } catch (RuntimeException e) {
                    plugin.warn("native imports in " + w.getName() + " failed: " + e);
                }
            }
        });
    }

    /** The roles in the world record, or null when Memories isn't running. */
    private List<String> recordedRoles() {
        try {
            MemoriesPlugin mp = MemoriesPlugin.get();
            if (mp == null) return null;
            List<String> out = new ArrayList<>();
            for (Memory m : new ArrayList<>(mp.getRecordedMemories())) {
                if (m instanceof NPCMemory && ((NPCMemory) m).getNpcRole() != null) out.add(((NPCMemory) m).getNpcRole());
            }
            return out;
        } catch (RuntimeException | LinkageError e) {
            if (!memoriesWarned) plugin.warn("Memories can't be read, so they aren't imported: " + e);
            memoriesWarned = true;
            return null;
        }
    }

    private void poll(World w, Store<EntityStore> s) {
        if (plugin.of(w) == null) return;
        Map<String, Seen> bySeen = seen.computeIfAbsent(w.getName(), x -> new HashMap<>());
        List<String> recorded = null;
        boolean recordedRead = false;
        Set<String> online = new HashSet<>();
        for (PlayerRef pr : w.getPlayerRefs()) {
            Ref<EntityStore> ref = pr.getReference();
            if (ref == null || !ref.isValid()) continue;
            String id = String.valueOf(pr.getUuid());
            online.add(id);
            plugin.seen(w, id);
            if (pr.getUsername() != null) FieldNotesCommand.SEEN.put(id, pr.getUsername());
            WorldKnowledge wk = plugin.of(w, id);
            if (wk == null) continue;
            if (pr.getUsername() != null) wk.playerSeen(id, pr.getUsername());
            Seen sn = bySeen.computeIfAbsent(id, x -> new Seen());
            Player player = s.getComponent(ref, Player.getComponentType());
            PlayerMemories mem = null;
            try {
                mem = s.getComponent(ref, PlayerMemories.getComponentType());
            } catch (RuntimeException | LinkageError ignored) {
                // Memories not running
            }
            Set<String> gathered = new HashSet<>();
            if (mem != null) {
                for (Memory m : new ArrayList<>(mem.getRecordedMemories())) {
                    if (m instanceof NPCMemory && ((NPCMemory) m).getNpcRole() != null) gathered.add(((NPCMemory) m).getNpcRole());
                }
            }
            if (!recordedRead) {
                recorded = recordedRoles();
                recordedRead = true;
            }
            PlayerConfigData cfg = player == null ? null : player.getPlayerConfigData();
            Set<String> undiscover = null;
            synchronized (plugin.core) {
                Imports im = wk.imports;
                // Learning.ImportNativeKnowledge off: the game's own record isn't copied, only the region they're in.
                boolean game = wk.settings().bool(knowitall.settings.Settings.IMPORT_NATIVE);
                // Memories at gathering: what's new in the player's own set since the last poll. On the first poll
                // everything in it counts: it was gathered by this player, whenever.
                for (String role : game ? gathered : Collections.<String>emptySet()) {
                    if (!sn.first && sn.gathered.contains(role)) continue;
                    if (im.memoryGathered(id, role, !sn.first)) wk.notes.toasts.announced(id, knowitall.id.SubjectRef.parse("creature:" + role));
                }
                sn.gathered = gathered;
                // Walking up to a creature or character meets it, in Adventure mode, as the game counts its own meetings.
                // One whose Memory the game gathers by coming close is left to the game, notice and all (imported above,
                // at the next look), unless they were made to forget it: the game never gathers a memory twice.
                if (player != null && player.getGameMode() == GameMode.Adventure) {
                    for (Near n : near(w, s, ref)) {
                        boolean gameMeets = n.gathers && !gathered.contains(n.name) && !im.forgotCreature(id, n.name);
                        if (gameMeets && game) continue;
                        if (im.met(id, n.name) && gameMeets) wk.notes.toasts.announced(id, knowitall.id.SubjectRef.parse("creature:" + n.name));
                    }
                }
                if (game && recorded != null && recorded.size() != sn.recorded) {
                    for (String role : recorded) im.memoryRecorded(id, role);
                    sn.recorded = recorded.size();
                }
                Set<String> zones = cfg == null || cfg.getDiscoveredZones() == null ? null : new HashSet<>(cfg.getDiscoveredZones());
                if (zones != null && !zones.equals(sn.zones)) {
                    for (String z : zones) {
                        // New in the game's set since the last look: the game has just discovered it, so they were there,
                        // even if they've already gone on.
                        if (sn.zones != null && !sn.zones.contains(z)) im.regionEntered(id, z, "server.map.region." + z);
                        if (game) im.regionDiscovered(id, z, "server.map.region." + z);
                    }
                    sn.zones = zones;
                }
                if (game && cfg != null) {
                    Set<String> recipes = cfg.getKnownRecipes();
                    if (recipes != null && recipes.size() != sn.recipes) {
                        for (String r : new ArrayList<>(recipes)) {
                            String item = recipeItem(r);
                            if (item != null) im.recipeKnown(id, item);
                        }
                        sn.recipes = recipes.size();
                    }
                    Map<String, Integer> rep = new TreeMap<>();
                    try {
                        rep.putAll(cfg.getReputationData());
                    } catch (RuntimeException ignored) {
                        // no reputation data
                    }
                    for (Map.Entry<String, Integer> e : rep.entrySet()) {
                        if (e.getValue() != null && !e.getValue().equals(sn.reputation.get(e.getKey()))) im.standing(id, e.getKey(), e.getValue(), !sn.first);
                    }
                    sn.reputation = rep;
                }
                knowitall.id.SubjectRef region = region(w, id);
                String in = region == null ? null : region.id();
                if (in != null && !in.equals(sn.region)) {
                    // One they were made to forget is learned anew by walking in, whichever way the setting is.
                    if (!im.regionEntered(id, in, "server.map.region." + in) && !game) im.regionDiscovered(id, in, "server.map.region." + in);
                }
                if (in != null && sn.region != null && !in.equals(sn.region)) wk.knowledge.deed(id, region, Knowledge.VISITED);
                if (in != null) sn.region = in;
                sn.first = false;
                if (zones != null) {
                    undiscover = im.forgottenRegions(id, zones);
                    String there = gameRegion(pr);
                    if (in != null) undiscover.remove(in);
                    if (there != null) undiscover.remove(there);
                }
            }
            if (undiscover != null && !undiscover.isEmpty()) undiscover(w, pr, pr.getUsername(), sn, undiscover);
            toasts(wk, pr, id);
            TransformComponent at = s.getComponent(ref, TransformComponent.getComponentType());
            if (at == null || at.getPosition() == null) continue;
            plugin.surroundings.near(w, s, wk, id, new org.joml.Vector3d(at.getPosition()));
            if (plugin.scenery() != null) plugin.scenery().guide(w, id, at.getPosition().x, at.getPosition().y, at.getPosition().z);
        }
        bySeen.keySet().retainAll(online);
    }

    /** A creature or character near a player: the name the game gives it, and whether the game gathers its Memory by coming close. */
    private record Near(String name, boolean gathers) {
    }

    /** How high a player's eyes are above their feet, in blocks. */
    private static final double EYE = 1.6;

    /**
     * The creatures and characters a player has walked up to: within the game's meeting distance and in sight. By the
     * name the game gives their memory when they have one, else their role's. Empty when the game's creatures can't be read.
     */
    private List<Near> near(World w, Store<EntityStore> s, Ref<EntityStore> player) {
        List<Near> out = new ArrayList<>();
        try {
            TransformComponent t = s.getComponent(player, TransformComponent.getComponentType());
            if (t == null || t.getPosition() == null) return out;
            SpatialResource<Ref<EntityStore>, EntityStore> npcs = s.getResource(NPCPlugin.get().getNpcSpatialResource());
            List<Ref<EntityStore>> found = new ArrayList<>();
            npcs.getSpatialStructure().collect(t.getPosition(), NEAR, found);
            for (Ref<EntityStore> r : found) {
                NPCComponent npc = r == null || !r.isValid() ? null : s.getComponent(r, NPCComponent.getComponentType());
                Role role = npc == null ? null : npc.getRole();
                if (npc == null || npc.getRoleName() == null) continue;
                TransformComponent at = s.getComponent(r, TransformComponent.getComponentType());
                if (at == null || at.getPosition() == null || !inSight(w, t.getPosition().x, t.getPosition().y + EYE, t.getPosition().z,
                    at.getPosition().x, at.getPosition().y, at.getPosition().z)) continue;
                boolean memory = role != null && role.isMemory();
                String named = memory ? role.getMemoriesNameOverride() : null;
                out.add(new Near(named != null && !named.isEmpty() ? named : npc.getRoleName(),
                    memory && role.getMemoriesUnlockedBy() == Role.MemoriesUnlockMethod.Proximity));
            }
        } catch (RuntimeException | LinkageError e) {
            if (!nearWarned) plugin.warn("creatures near a player can't be read, so walking up to one doesn't meet it: " + e);
            nearWarned = true;
        }
        return out;
    }

    /** Whether nothing solid stands between the eyes and a creature standing at x, y, z: its middle or its head. */
    static boolean inSight(World w, double ex, double ey, double ez, double x, double y, double z) {
        return clear(w, ex, ey, ez, x, y + 0.5, z) || clear(w, ex, ey, ez, x, y + 1.5, z);
    }

    private static boolean clear(World w, double ox, double oy, double oz, double tx, double ty, double tz) {
        double dx = tx - ox, dy = ty - oy, dz = tz - oz;
        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (d < 1) return true;
        return TargetUtil.getTargetLocation(w, Natives::blocksSight, ox, oy, oz, dx / d, dy / d, dz / d, d - 0.5) == null;
    }

    /** A block that hides what's behind it: a solid one. Leaves, glass, fences and water don't. */
    static boolean blocksSight(int id) {
        if (id == BlockType.EMPTY_ID) return false;
        BlockType b = BlockType.getAssetMap().getAsset(id);
        return b != null && b.getOpacity() == Opacity.Solid;
    }

    /** The region the game has them in, or null. */
    private static String gameRegion(PlayerRef player) {
        try {
            WorldMapTracker t = player.getWorldMapTracker();
            WorldMapTracker.ZoneDiscoveryInfo z = t == null ? null : t.getCurrentZone();
            return z == null ? null : z.regionName();
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    private boolean undiscoverWarned;

    /**
     * Has the game forget regions an operator made this player forget (CONTRACT.md §12.6), so walking in is a discovery
     * again, with the game's own title. On the world's thread, as {@code undiscoverZones} sends the map's settings.
     */
    private void undiscover(World w, PlayerRef player, String who, Seen sn, Set<String> regions) {
        try {
            WorldMapTracker t = player.getWorldMapTracker();
            if (t == null || !t.undiscoverZones(w, regions)) return;
            if (sn.zones != null) sn.zones.removeAll(regions);
            plugin.info("the game forgets " + regions + " for " + who + ", as their notes did");
        } catch (RuntimeException | LinkageError e) {
            if (!undiscoverWarned) plugin.warn("the game's discovered regions can't be changed, so a forgotten one has no title when found again: " + e);
            undiscoverWarned = true;
        }
    }

    /** The game's own picture for knowledge gained, for what has no icon. */
    private static final String PICTURE = "NotificationIcons/MemoriesIcon.png";

    /** What they've learned since the last look, as notices at the side of the screen. */
    private void toasts(WorldKnowledge wk, PlayerRef pr, String id) {
        List<Toasts.Toast> show;
        synchronized (plugin.core) {
            show = wk.notes.toasts.take(id, FieldNotesCommand.NAMES);
        }
        for (Toasts.Toast t : show) {
            String item = t.icon == null ? null : FieldNotesPage.iconItem(wk, t.icon);
            Message title = Message.raw(t.title);
            Message text = Message.raw(t.text);
            if (item == null) NotificationUtil.sendNotification(pr.getPacketHandler(), title, text, PICTURE, NotificationStyle.Default);
            else NotificationUtil.sendNotification(pr.getPacketHandler(), title, text, new ItemStack(item, 1).toPacket(), NotificationStyle.Default);
        }
    }

    /** The region a player in this world is in, as a subject, or null. On the world's thread. */
    static knowitall.id.SubjectRef region(World w, String player) {
        try {
            Ref<EntityStore> ref = w.isInThread() ? w.getEntityStore().getRefFromUUID(java.util.UUID.fromString(player)) : null;
            PlayerRef p = ref == null || !ref.isValid() ? null : ref.getStore().getComponent(ref, PlayerRef.getComponentType());
            var zone = p == null || p.getWorldMapTracker() == null ? null : p.getWorldMapTracker().getCurrentZone();
            return zone == null || zone.regionName() == null ? null : knowitall.id.SubjectRef.parse("place:" + zone.regionName());
        } catch (RuntimeException e) {
            return null; // no such player, or the map isn't up
        }
    }

    /** A known-recipe key's item: the recipe's primary output, or the key itself when it names an item. */
    static String recipeItem(String key) {
        try {
            CraftingRecipe r = CraftingRecipe.getAssetMap().getAsset(key);
            if (r != null) {
                MaterialQuantity out = r.getPrimaryOutput();
                if (out != null && out.getItemId() != null) return out.getItemId();
            }
        } catch (RuntimeException ignored) {
            // fall through
        }
        return key;
    }
}
