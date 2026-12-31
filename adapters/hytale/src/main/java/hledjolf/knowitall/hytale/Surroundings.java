package hledjolf.knowitall.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.NPCPlugin;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.lore.Teachers;
import knowitall.sidecar.Where;
import org.joml.Vector3d;

/**
 * Places, creatures and stones that teach by being there (LORE-AND-SONGS.md §10.2): where a player is and what lives
 * around them, for {@link Teachers}, which decides the rest, and what they're told of it.
 */
final class Surroundings {
    private final KnowItAllPlugin plugin;
    private boolean warned;
    /** Replaced by the self-test: a headless server has nobody to tell. */
    BiConsumer<String, Message> say = (player, line) -> {
        PlayerRef p = Universe.get().getPlayer(UUID.fromString(player));
        if (p != null) p.sendMessage(line);
    };

    Surroundings(KnowItAllPlugin plugin) {
        this.plugin = plugin;
    }

    /** What's known of a spot: its region by the player's, its building by Proscenium. On the world's thread. */
    Where.Spot spot(World w, String player, int x, int y, int z) {
        SubjectRef region = Containers.place(w, UUID.fromString(player));
        Scenery s = plugin.scenery();
        return new Where.Spot(region == null ? null : region.id(), s == null ? null : s.kinds(w, x, y, z), s != null && s.underground(w, x, y, z));
    }

    /** Asked for each player every two seconds, on their world's thread. */
    void near(World w, Store<EntityStore> s, WorldKnowledge wk, String player, Vector3d at) {
        List<Teachers.Lesson> got;
        synchronized (plugin.core) {
            if (!wk.teachers.any()) return;
            got = wk.teachers.near(player, new Around(w, s, player, at));
        }
        tell(wk, player, got);
    }

    /** A player has looked a block over. On the world's thread. */
    void look(World w, WorldKnowledge wk, String player, SubjectRef block, int x, int y, int z) {
        List<Teachers.Lesson> got;
        synchronized (plugin.core) {
            if (block == null || wk.sidecars.teachers.isEmpty()) return;
            got = wk.teachers.look(player, block, spot(w, player, x, y, z));
        }
        tell(wk, player, got);
    }

    /** What a player's surroundings are, each part looked up once and only when it's asked for. */
    private final class Around implements Teachers.Here {
        private final World w;
        private final Store<EntityStore> s;
        private final String player;
        private final Vector3d at;
        private Where.Spot spot;
        private final Map<Integer, List<SubjectRef>> living = new HashMap<>();

        Around(World w, Store<EntityStore> s, String player, Vector3d at) {
            this.w = w;
            this.s = s;
            this.player = player;
            this.at = at;
        }

        @Override
        public Where.Spot spot() {
            if (spot == null) spot = Surroundings.this.spot(w, player, (int) Math.floor(at.x), (int) Math.floor(at.y), (int) Math.floor(at.z));
            return spot;
        }

        @Override
        public int creatures(Predicate<SubjectRef> of, int within) {
            int n = 0;
            for (SubjectRef c : living.computeIfAbsent(within, r -> living(s, at, r))) {
                if (of.test(c)) n++;
            }
            return n;
        }
    }

    /** The living creatures within so many blocks, one entry each. */
    private List<SubjectRef> living(Store<EntityStore> s, Vector3d at, int within) {
        List<SubjectRef> out = new ArrayList<>();
        try {
            SpatialResource<Ref<EntityStore>, EntityStore> npcs = s.getResource(NPCPlugin.get().getNpcSpatialResource());
            List<Ref<EntityStore>> found = new ArrayList<>();
            npcs.getSpatialStructure().collect(at, within, found);
            for (Ref<EntityStore> r : found) {
                NPCComponent npc = r == null || !r.isValid() ? null : s.getComponent(r, NPCComponent.getComponentType());
                if (npc == null || npc.getRoleName() == null || s.getComponent(r, DeathComponent.getComponentType()) != null) continue;
                SubjectRef c = SubjectRef.parse("creature:" + npc.getRoleName());
                if (c != null) out.add(c);
            }
        } catch (RuntimeException | LinkageError e) {
            if (!warned) plugin.warn("creatures near a player can't be read, so none of them teaches anything: " + e);
            warned = true;
        }
        return out;
    }

    /** Its own line first, then the words they made out. */
    private void tell(WorldKnowledge wk, String player, List<Teachers.Lesson> got) {
        for (Teachers.Lesson l : got) {
            if (l.teacher.line != null) say.accept(player, Message.translation(l.teacher.line));
            for (Map.Entry<SubjectRef, String> g : l.gave.entrySet()) {
                if (g.getKey().kind() == Kind.TUNE) {
                    say.accept(player, Message.translation("knowitall.songs.tune").param("tune", name(wk, g.getKey())));
                    continue;
                }
                String words;
                synchronized (plugin.core) {
                    words = wk.songs.shown(player, g.getKey(), key -> FieldNotesCommand.name(null, key));
                }
                if (words == null) say.accept(player, Message.translation("knowitall.teachers.faint"));
                else say.accept(player, Message.translation(l.teacher.read ? "knowitall.teachers.read" : "knowitall.teachers.heard").param("words", words));
            }
        }
    }

    private String name(WorldKnowledge wk, SubjectRef ref) {
        synchronized (plugin.core) {
            var s = wk.store.subject(ref);
            return FieldNotesCommand.name(ref, s == null ? null : s.names);
        }
    }

    /** What CustomAffordances' verbs come to that are looking a thing over. */
    static final Set<String> LOOKING = Set.of("examine", "browse");
}
