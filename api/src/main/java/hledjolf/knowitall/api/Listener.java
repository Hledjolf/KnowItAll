package hledjolf.knowitall.api;

/**
 * Change events, on the game thread, after the write is applied. Events for implicit entries are
 * delivered too, under the display rule. Every method has an empty default.
 */
public interface Listener {
    /** {@code change}: learned, strengthened, updated, identified, promoted, stale. */
    default void knowledgeChanged(String player, String subject, String fact, String change, String display) {
    }

    default void unknownCreated(String player, String subject, String hintKey) {
    }

    default void collectionRevealed(String player, String set, boolean totalRevealed) {
    }

    /**
     * Since 1.3: a current name of {@code subject} (its entry {@code entry}) refers to {@code renamed}, whose current names
     * just changed. The name's owner may want to describe it afresh. Not about any player.
     */
    default void nameReferenceChanged(String subject, String entry, String renamed) {
    }
}
