package knowitall.engine;

import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;
import knowitall.id.Kind;
import knowitall.id.SubjectRef;
import knowitall.model.Source;
import knowitall.model.SourceType;
import knowitall.model.Subject;
import knowitall.model.SubjectStatus;

/**
 * The game's own per-player knowledge, copied in (MODEL.md §5; storage decision 3: one-way and safe to repeat). The
 * adapter reads the native state and calls these; each one changes nothing when called again with the same state.
 * Each returns whether anything changed.
 */
public final class Imports {
    private final Knowledge k;

    public Imports(Knowledge k) {
        this.k = k;
    }

    private Source experience() {
        return new Source(SourceType.EXPERIENCE, null, "trusted", k.now());
    }

    private Source world() {
        return new Source(SourceType.WORLD, Knowledge.SELF, "trusted", k.now());
    }

    private boolean present(SubjectRef ref) {
        Subject s = ref == null ? null : k.store().subject(ref);
        return s != null && s.status() == SubjectStatus.PRESENT;
    }

    private static SubjectRef ref(Kind kind, String id) {
        if (id == null || id.isEmpty()) return null;
        try {
            return new SubjectRef(kind, id);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * The game remembers what an operator made the player forget (CONTRACT.md §12.6). Its old record doesn't give that back;
     * once they've learned of it again some other way, it's imported as before.
     */
    private boolean forgotten(String player, SubjectRef ref) {
        return k.store().player(player).unlearned().contains(ref);
    }

    /** Memories, at gathering: the memory of a creature is in the player's own set. {@code encountered}, first-hand. */
    public boolean memoryGathered(String player, String role) {
        return memoryGathered(player, role, false);
    }

    /** {@code now}: gathered since the last look, rather than found in the record. */
    public boolean memoryGathered(String player, String role, boolean now) {
        SubjectRef r = ref(Kind.CREATURE, role);
        if (!present(r) || (!now && forgotten(player, r))) return false;
        return k.importFact(player, r, "encountered", true, experience()) != null;
    }

    /**
     * A creature or character the player walked up to (CONTRACT.md §12.5): within the game's own meeting distance and in
     * sight, in Adventure mode. Met, first-hand, whether or not the game keeps a Memory of it, so other mods' characters
     * are met as the game's own creatures are. One they were made to forget (§12.6) is met again the same way, as the
     * first time, notice and all: the game never gathers a memory twice, and its Memories aren't taken away. Whether it
     * was learned; false for one already met, so the adapter may ask as often as it looks.
     */
    public boolean met(String player, String role) {
        SubjectRef r = ref(Kind.CREATURE, role);
        if (!present(r)) return false;
        knowitall.model.Entry e = k.store().player(player).entry(r);
        knowitall.model.Belief b = e == null ? null : e.belief("encountered");
        if (b != null && !b.said().isEmpty() && Boolean.TRUE.equals(b.value())) return false;
        return k.importFact(player, r, "encountered", true, experience()) != null;
    }

    /** Whether the player was made to forget this creature, and hasn't met it since. */
    public boolean forgotCreature(String player, String role) {
        SubjectRef r = ref(Kind.CREATURE, role);
        return r != null && forgotten(player, r);
    }

    /** Memories, at recording: the creature is in the world record. Every player gets {@code exists} ("known of"). */
    public boolean memoryRecorded(String player, String role) {
        SubjectRef r = ref(Kind.CREATURE, role);
        if (!present(r) || forgotten(player, r)) return false;
        return k.importFact(player, r, "exists", true, world()) != null;
    }

    /**
     * Zone and region discovery: the region is in the player's discovered set. {@code visited} and {@code named}
     * (its name key), first-hand. The region becomes a subject the first time anyone discovers it (source adapter).
     */
    public boolean regionDiscovered(String player, String region, String nameKey) {
        SubjectRef r = ref(Kind.PLACE, region);
        return r != null && !forgotten(player, r) && region(player, r, nameKey);
    }

    /**
     * The player came into a region. The game counts it as discovered once, for good, so only one they were made to forget
     * is learned this way.
     */
    public boolean regionEntered(String player, String region, String nameKey) {
        SubjectRef r = ref(Kind.PLACE, region);
        return r != null && forgotten(player, r) && region(player, r, nameKey);
    }

    /**
     * Of the regions the game counts as discovered, those an operator made this player forget (CONTRACT.md §12.6). The
     * adapter has the game forget them too, once the player is out of them, so that walking in is a discovery again, with
     * the game's own title, and {@link #regionEntered} learns it here at the same moment.
     */
    public Set<String> forgottenRegions(String player, Collection<String> discovered) {
        Set<String> out = new TreeSet<>();
        if (discovered == null) return out;
        Set<SubjectRef> unlearned = k.store().player(player).unlearned();
        if (unlearned.isEmpty()) return out;
        for (String z : discovered) {
            SubjectRef r = ref(Kind.PLACE, z);
            if (r != null && unlearned.contains(r)) out.add(z);
        }
        return out;
    }

    private boolean region(String player, SubjectRef r, String nameKey) {
        Subject s = k.adapterSubject(r, "hytale", nameKey, null);
        if (s.status() != SubjectStatus.PRESENT) return false;
        boolean a = k.importFact(player, r, "visited", true, experience()) != null;
        boolean b = nameKey != null && k.importFact(player, r, "named", nameKey, experience()) != null;
        return a || b;
    }

    /** Known recipes: {@code learned} on the recipe's item, first-hand. */
    public boolean recipeKnown(String player, String itemId) {
        SubjectRef r = ref(Kind.ITEM, itemId);
        if (!present(r) || forgotten(player, r)) return false;
        return k.importFact(player, r, "learned", true, experience()) != null;
    }

    /** Reputation: {@code standing} on the {@code people} subject, from the game (source world). Follows the number. */
    public boolean standing(String player, String group, long value) {
        return standing(player, group, value, false);
    }

    /** {@code now}: it moved since the last look, rather than being found in the record. */
    public boolean standing(String player, String group, long value, boolean now) {
        SubjectRef r = ref(Kind.PEOPLE, group);
        if (r == null || (!now && forgotten(player, r))) return false;
        Subject s = k.adapterSubject(r, "hytale", null, null);
        if (s.status() != SubjectStatus.PRESENT) return false;
        boolean a = k.importFact(player, r, "exists", true, world()) != null;
        boolean b = k.importFact(player, r, "standing", value, world()) != null;
        return a || b;
    }
}
