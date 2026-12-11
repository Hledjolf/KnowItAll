package knowitall.id;

/**
 * A subject reference: a kind and an id (MODEL.md §2). Text form {@code <kind>:<id>}, split at the first
 * colon; kinds hold no colon, ids may ({@code place:Hledjolf:HalsMapper/landmark_1}). The id is a game id in the
 * game's own spelling, or a qualified content id {@code <mod id>/<id>}.
 */
public final class SubjectRef implements Comparable<SubjectRef> {
    private final Kind kind;
    private final String id;

    public SubjectRef(Kind kind, String id) {
        if (kind == null) throw new IllegalArgumentException("no kind");
        if (!validId(id)) throw new IllegalArgumentException("bad id: " + id);
        this.kind = kind;
        this.id = bare(id);
    }

    /**
     * A game id written with its game's prefix ({@code hytale:Skeleton_Archer}, as CommandDeck's loot rules write
     * them) is the bare game id (CONTRACT.md §6, "Game ids with a game prefix"). Only an id with no {@code /} has a
     * game prefix, and the prefix is one lower-case word ({@code a-z 0-9 _}); mod content ids always hold a {@code /}.
     */
    static String bare(String id) {
        if (id.indexOf('/') >= 0) return id;
        int colon = id.indexOf(':');
        if (colon <= 0 || colon == id.length() - 1) return id;
        for (int i = 0; i < colon; i++) {
            char c = id.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_')) return id;
        }
        return id.substring(colon + 1);
    }

    public Kind kind() {
        return kind;
    }

    public String id() {
        return id;
    }

    /** The mod id of a qualified content id ({@code Hledjolf:HalsMapper} for {@code Hledjolf:HalsMapper/x}), or null for a game id. */
    public String owner() {
        int slash = id.lastIndexOf('/');
        return slash < 0 ? null : id.substring(0, slash);
    }

    /** Parses {@code <kind>:<id>}; null when it isn't one. */
    public static SubjectRef parse(String text) {
        if (text == null) return null;
        int colon = text.indexOf(':');
        if (colon <= 0) return null;
        Kind k = Kind.of(text.substring(0, colon));
        String id = text.substring(colon + 1);
        if (k == null || !validId(id)) return null;
        return new SubjectRef(k, id);
    }

    /**
     * A mod's own content: the short id a sidecar declares ({@code easter_bunny}) qualified by its mod id
     * (MOD-FOLDER-STANDARD.md, "Qualified content ids"). References elsewhere are always written in full, and an id
     * with no {@code /} is the game's own.
     */
    public static SubjectRef own(Kind kind, String mod, String shortId) {
        if (mod == null || mod.isEmpty() || shortId == null || shortId.indexOf('/') >= 0) {
            throw new IllegalArgumentException("bad own id: " + mod + " / " + shortId);
        }
        return new SubjectRef(kind, mod + "/" + shortId);
    }

    static boolean validId(String id) {
        if (id == null || id.isEmpty()) return false;
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            if (c <= ' ' || c == 127) return false;
        }
        return !id.startsWith("/") && !id.endsWith("/");
    }

    public String text() {
        return kind.text() + ":" + id;
    }

    @Override
    public String toString() {
        return text();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof SubjectRef && ((SubjectRef) o).kind == kind && ((SubjectRef) o).id.equals(id);
    }

    @Override
    public int hashCode() {
        return kind.hashCode() * 31 + id.hashCode();
    }

    @Override
    public int compareTo(SubjectRef o) {
        int c = kind.text().compareTo(o.kind.text());
        return c != 0 ? c : id.compareTo(o.id);
    }
}
