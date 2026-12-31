package hledjolf.knowitall.hytale;

import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import hledjolf.bonus.api.Bonuses;
import hledjolf.bonus.api.KindSpec;
import hledjolf.bonus.api.Registered;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.joml.Vector3d;

/**
 * What makes a bard: three kinds of bonus that CommandDeck adds up from whatever gives them (a skill, a buff, a server's
 * own rule), so none of those mods needs anything from KnowItAll.
 */
final class Bards {
    /** Fewer hearings to learn a line: +0.5 halves them, +1 makes once enough. */
    static final String HEARINGS = "knowitall:hearings_to_learn";
    /** Keen hearing, the listener's own: hears songs from further off, +0.5 half as far again. */
    static final String RADIUS = "knowitall:hearing_radius";
    /** Voice projection, the singer's: everybody hears them from further off, +0.5 half as far again. */
    static final String VOICE = "knowitall:voice_projection";

    private Bards() {
    }

    static void register(KnowItAllPlugin plugin) {
        try {
            Bonuses b = Bonuses.lookup();
            if (b == null) return;
            kind(plugin, b, HEARINGS, "Fewer hearings to learn a line of a song: +0.5 halves them, +1 makes once enough");
            kind(plugin, b, RADIUS, "Keen hearing: hears songs from further off, +0.5 half as far again");
            kind(plugin, b, VOICE, "Voice projection: everyone hears this singer from further off, +0.5 half as far again");
        } catch (RuntimeException | LinkageError e) {
            plugin.warn("no bonuses to hearing songs: " + e);
        }
    }

    private static void kind(KnowItAllPlugin plugin, Bonuses b, String id, String says) {
        // Linear: what a skill says it gives is what it gives.
        Registered r = b.registerKind(Singing.OWNER, id, new KindSpec(says, 1.0, -1.0, KindSpec.LINEAR, Map.of()));
        if (!r.ok()) plugin.warn("no bonus " + id + ": " + r.reason());
    }

    /** The player's bonus now, on their world's thread; 0 without one. */
    static double bonus(KnowItAllPlugin plugin, String kind, World w, String player) {
        if (w == null || !w.isInThread()) return 0;
        try {
            Bonuses b = Bonuses.lookup();
            return b == null ? 0 : b.bonus(kind, player, Map.of(), w.getName(), null).value();
        } catch (RuntimeException | LinkageError e) {
            plugin.warn("the bonus " + kind + " couldn't be asked: " + e);
            return 0;
        }
    }

    /** How far off one listener hears one singer: the song's range, by the listener's ears and by the singer's voice. */
    static double range(double radius, double keen, double voice) {
        return radius * (1 + keen) * (1 + voice);
    }

    /** Who hears a song sung here: those within its range, by each one's own ears and the singer's voice. */
    static List<PlayerRef> hearers(KnowItAllPlugin plugin, World w, Vector3d at, double radius, String singer) {
        List<PlayerRef> out = new ArrayList<>();
        double voice = bonus(plugin, VOICE, w, singer);
        for (PlayerRef p : Singing.near(w, at, range(radius, 1, voice))) { // no bonus is more than 1
            Vector3d q = Singing.position(w, p.getUuid());
            if (q != null && q.distance(at) <= range(radius, bonus(plugin, RADIUS, w, p.getUuid().toString()), voice)) out.add(p);
        }
        return out;
    }
}
