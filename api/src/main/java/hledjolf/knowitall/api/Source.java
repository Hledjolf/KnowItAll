package hledjolf.knowitall.api;

/**
 * Where a belief came from. {@code type}: experience, text, triangulation, enemy, practice, hearsay
 * or shared; callers may not claim world or operator. {@code id}: a book, NPC, mod or player id, or null.
 * {@code trust}: trusted, untrusted or earned:&lt;score&gt;.
 */
public final class Source {
    public final String type;
    public final String id;
    public final String trust;

    public Source(String type, String id, String trust) {
        this.type = type;
        this.id = id;
        this.trust = trust;
    }

    public static Source experience() {
        return new Source("experience", null, "trusted");
    }

    public static Source text(String bookId, boolean trusted) {
        return new Source("text", bookId, trusted ? "trusted" : "untrusted");
    }
}
