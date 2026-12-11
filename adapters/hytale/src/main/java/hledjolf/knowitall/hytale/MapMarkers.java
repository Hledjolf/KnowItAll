package hledjolf.knowitall.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.system.tick.TickingSystem;
import com.hypixel.hytale.math.vector.Transform;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.universe.world.worldmap.WorldMapManager;
import com.hypixel.hytale.server.core.universe.world.worldmap.markers.MapMarkerBuilder;
import com.hypixel.hytale.server.core.universe.world.worldmap.markers.MarkersCollector;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import knowitall.id.Kind;
import knowitall.notes.Markers;

/**
 * The markers players switched on in Field Notes, on the game's own map. Which ones is core ({@link Markers}).
 * <p><b>Threads</b> (Hal's Mapper's finding, 2026-11-11): the game asks a provider on its world-map thread, where the
 * entity store may not be touched, and an exception there ends the map for the session. So once a second, on the world's
 * own thread, {@link #refresh} makes a list for each player there, and {@link Provider#update} only reads it.
 */
final class MapMarkers {
    static final String KEY = "knowitall";
    static final long EVERY = 20;

    /** One marker as drawn. */
    record Drawn(String id, String image, double x, double y, double z, String label) {}

    private final KnowItAllPlugin plugin;
    private final Map<World, Provider> providers = Collections.synchronizedMap(new WeakHashMap<>());

    MapMarkers(KnowItAllPlugin plugin) {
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
                if (w == null || w.getTick() % EVERY != 0) return;
                try {
                    refresh(w, s);
                } catch (RuntimeException e) {
                    plugin.warn("map markers in " + w.getName() + " failed: " + e);
                }
            }
        });
    }

    /** On the world's thread: what each player in it has on their map. A world gets its provider with its first look. */
    void refresh(World w, Store<EntityStore> s) {
        if (plugin.of(w) == null || w.getWorldMapManager() == null) return;
        Provider p = providers.get(w);
        if (p == null) {
            p = new Provider();
            providers.put(w, p);
            w.getWorldMapManager().addMarkerProvider(KEY, p);
        }
        Map<Player, List<Drawn>> next = new IdentityHashMap<>();
        for (PlayerRef pr : w.getPlayerRefs()) {
            Ref<EntityStore> ref = pr.getReference();
            if (ref == null || !ref.isValid()) continue;
            Player player = s.getComponent(ref, Player.getComponentType());
            String id = String.valueOf(pr.getUuid());
            WorldKnowledge wk = plugin.of(w, id);
            if (player != null && wk != null) next.put(player, drawn(wk, w, id));
        }
        p.shown = Collections.unmodifiableMap(next);
    }

    List<Drawn> drawn(WorldKnowledge wk, World w, String player) {
        List<Drawn> out = new ArrayList<>();
        synchronized (plugin.core) {
            for (Markers.Drawn d : wk.notes.markers.drawn(player, w.getName(), FieldNotesCommand.NAMES)) {
                out.add(new Drawn(KEY + ":" + d.subject.text(), image(d), d.x + 0.5, d.y, d.z + 0.5, d.label));
            }
        }
        return List.copyOf(out);
    }

    /** One of the game's own marker images ({@code Common/UI/WorldMap/MapMarkers}). */
    static String image(Markers.Drawn d) {
        if (d.unknown) return "Coordinate.png";
        if (d.subject.kind() == Kind.CREATURE) return "HuntSite.png";
        if (d.subject.kind() == Kind.BLOCK || d.subject.kind() == Kind.ITEM) return "UserB.png";
        return "Prefab.png";
    }

    Provider provider(World w) {
        return providers.get(w);
    }

    final class Provider implements WorldMapManager.MarkerProvider {
        volatile Map<Player, List<Drawn>> shown = Collections.emptyMap();
        volatile boolean warned;

        /** On the game's world-map thread: reads the list, never the player, and never throws. */
        @Override
        public void update(World world, Player player, MarkersCollector out) {
            try {
                List<Drawn> list = player == null ? null : shown.get(player);
                if (list == null) return;
                for (Drawn d : list) {
                    out.add(new MapMarkerBuilder(d.id(), d.image(), new Transform(d.x(), d.y(), d.z())).withCustomName(d.label()).build());
                }
            } catch (Throwable t) {
                if (!warned) plugin.warn("map markers skipped after an error (logged once): " + t);
                warned = true;
            }
        }
    }
}
