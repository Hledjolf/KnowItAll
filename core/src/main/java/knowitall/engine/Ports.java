package knowitall.engine;

import knowitall.id.SubjectRef;
import knowitall.model.Time;
import knowitall.odds.RuledOdds;

/** What the engine asks of the adapter (MODEL.md §1): the clock, installed mods, condition answers, a log. */
public interface Ports {
    /** Now: the world tick and the wall clock. */
    Time now();

    /** Whether a mod (by its id, {@code Group:Name} on Hytale) is installed. */
    boolean installed(String modId);

    /**
     * Evaluates a condition (CommandDeck's condition JSON) for a player: {@code TRUE}, {@code FALSE} or
     * {@code UNKNOWN}. Without the condition library, always {@code UNKNOWN}.
     */
    String evaluate(String player, String conditionJson);

    void log(String message);

    /**
     * A reference that's no subject yet: whether the adapter knows of such a thing, and has made it one ({@link Places}:
     * Proscenium's buildings become subjects when somebody learns of them).
     */
    default boolean discover(SubjectRef ref) {
        return false;
    }

    /** The building (one of Proscenium's places) a position is in, as a subject that's there; null for none. */
    default SubjectRef building(java.util.Map<String, Object> at) {
        return null;
    }

    /** The region the player is in now, as the game has it, or null when there's none or the player is away. */
    default SubjectRef region(String player) {
        return null;
    }

    /**
     * What a subject can drop for this player now by an action, with every loot rule and bonus applied (CommandDeck's
     * odds). {@code list} is the list the source rolls by itself, or null. Null when it can't be told (the player is
     * away, or the rules don't reach the action): beliefs then show without a bonus.
     */
    default RuledOdds oddsNow(String player, SubjectRef subject, String action, String list) {
        return null;
    }

    /** The player's own bonus on how much this subject gives by this action, as a fraction (0.12 is +12%); 0 for none. */
    default double bonusNow(String player, SubjectRef subject, String action, String list) {
        return 0;
    }
}
