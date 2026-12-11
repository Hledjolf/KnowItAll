package knowitall.id;

/** Subject kinds (MODEL.md §2; KNOWLEDGE-CATEGORIES.md axis 1). */
public enum Kind {
    ITEM("item"),
    BLOCK("block"),
    CREATURE("creature"),
    PEOPLE("people"),
    PLACE("place"),
    SET("set"),
    BOOK("book"),
    /** A piece of text a player can know: a line of a song, a saying (format 1.1, LORE-AND-SONGS.md §2). */
    LORE("lore"),
    /** Music a player can know (format 1.1). */
    TUNE("tune"),
    /** Reserved for after 1.0. */
    EVENT("event"),
    /** Reserved for after 1.0. */
    CLAIM("claim"),
    /** Reserved for after 1.0. */
    MARK("mark"),
    /** Reserved for after 1.0. */
    OBJECT("object");

    private final String text;

    Kind(String text) {
        this.text = text;
    }

    public String text() {
        return text;
    }

    /** The kind spelled {@code text}, or null. */
    public static Kind of(String text) {
        for (Kind k : values()) {
            if (k.text.equals(text)) return k;
        }
        return null;
    }
}
